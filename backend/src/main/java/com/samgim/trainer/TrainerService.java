package com.samgim.trainer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.Exercise;
import com.samgim.common.IdCursor;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.media.MediaStorage;
import com.samgim.media.MediaUrls;
import com.samgim.media.PhotoSanitizer;
import com.samgim.user.UserLocks;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

@Service
@Transactional(readOnly = true)
class TrainerService {
    private static final int CALL_MINUTES = 15;
    private static final long MAX_PHOTO_BYTES = 5L * 1024 * 1024;

    private final TrainerRepository trainers;
    private final CallStatusResolver callStatuses;
    private final MediaStorage storage;
    private final MediaUrls urls;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;
    private final UserLocks users;

    TrainerService(TrainerRepository trainers, CallStatusResolver callStatuses, MediaStorage storage, MediaUrls urls,
                   PlatformTransactionManager transactionManager, ApplicationEventPublisher events,
                   UserLocks users) {
        this.users = users;
        this.trainers = trainers;
        this.callStatuses = callStatuses;
        this.storage = storage;
        this.urls = urls;
        this.events = events;
        // 클래스의 readOnly 설정과 무관하게 쓰기 트랜잭션을 연다.
        this.transaction = new TransactionTemplate(transactionManager);
    }

    CursorPage<TrainerResponse> list(Exercise exercise, CallStatus callStatus, Integer maxCallPrice,
                                     Integer size, String cursor) {
        if (maxCallPrice != null && maxCallPrice < 0) {
            throw InvalidInput.field("maxCallPrice", "가격은 0 이상이어야 합니다.");
        }
        int limit = Cursors.resolveSize(size);
        long afterId = cursor == null ? 0 : IdCursor.decode(cursor);
        var statuses = callStatuses.snapshot();

        var profiles = trainers.findPage(afterId,
                callStatus == null || callStatus == CallStatus.BUSY,
                callStatus == null || callStatus == CallStatus.AVAILABLE,
                callStatus == null || callStatus == CallStatus.OFFLINE,
                nonEmpty(statuses.busy()), nonEmpty(statuses.online()), exercise, maxCallPrice,
                Instant.now(), PageRequest.of(0, limit + 1));
        if (profiles.isEmpty()) {
            return new CursorPage<>(List.of(), null);
        }
        boolean hasNextPage = profiles.size() > limit;
        if (hasNextPage) {
            profiles = profiles.subList(0, limit);
        }

        var specialties = trainers.findSpecialties(profiles.stream().map(TrainerProfile::getUserId).toList())
                .stream()
                .collect(groupingBy(TrainerRepository.Specialty::getUserId,
                        mapping(TrainerRepository.Specialty::getExercise, toList())));
        var items = profiles.stream()
                .map(profile -> toResponse(profile, specialties.getOrDefault(profile.getUserId(), List.of()), statuses))
                .toList();
        String nextCursor = hasNextPage ? IdCursor.encode(items.getLast().id()) : null;
        return new CursorPage<>(items, nextCursor);
    }

    TrainerResponse detail(long trainerId) {
        var profile = trainers.findVisible(trainerId, Instant.now()).orElseThrow(NotFound::create);
        return toResponse(profile, specialtiesOf(trainerId), callStatuses.snapshot());
    }

    MyTrainerResponse me(long trainerId) {
        var profile = findTrainer(trainerId);
        return MyTrainerResponse.of(toResponse(profile, specialtiesOf(trainerId), callStatuses.snapshot()), profile);
    }

    @Transactional
    MyTrainerResponse update(long trainerId, TrainerProfileRequest request) {
        var profile = lock(trainerId);
        profile.update(request);
        return MyTrainerResponse.of(toResponse(profile, request.specialties(), callStatuses.snapshot()), profile);
    }

    // 파일을 다루는 동안 DB 연결을 잡지 않는다.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    PhotoResponse changePhoto(long trainerId, MultipartFile file) {
        if (file.getSize() > MAX_PHOTO_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "사진은 5MB 이하여야 합니다.");
        }
        var photo = PhotoSanitizer.sanitize(read(file));
        String key = UUID.randomUUID().toString().replace("-", "") + "." + photo.extension();
        storage.savePhoto(key, photo.bytes());

        Optional<String> previous;
        try {
            previous = replacePhotoKey(trainerId, key);
        } catch (RuntimeException | Error exception) {
            storage.deletePhoto(key);
            throw exception;
        }
        previous.ifPresent(storage::deletePhoto);
        return new PhotoResponse(urls.photo(key));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void deletePhoto(long trainerId) {
        replacePhotoKey(trainerId, null).ifPresent(storage::deletePhoto);
    }

    @Transactional
    AvailabilityResponse updateAvailability(long trainerId, boolean available) {
        var profile = lock(trainerId);
        if (profile.getApprovalStatus() != ApprovalStatus.APPROVED) {
            throw new ApiException(HttpStatus.CONFLICT, "TRAINER_NOT_APPROVED", "승인된 트레이너만 통화를 받을 수 있어요.");
        }
        // 정지와 겹치면 잠금을 기다린 뒤에 온다. 정지가 끈 설정을 다시 켜지 않는다.
        if (available) {
            profile.requireNotSuspended(Instant.now());
        }
        profile.setAvailable(available);
        events.publishEvent(new TrainerStatusTrigger(trainerId));
        return new AvailabilityResponse(available, callStatuses.snapshot().resolve(trainerId, available));
    }

    /** 커밋한 뒤 이전 키를 돌려준다. */
    private Optional<String> replacePhotoKey(long trainerId, String key) {
        return transaction.execute(status -> {
            var profile = lock(trainerId);
            var previous = Optional.ofNullable(profile.getPhotoKey());
            profile.setPhotoKey(key);
            return previous;
        });
    }

    private TrainerProfile findTrainer(long trainerId) {
        return trainers.findTrainer(trainerId).orElseThrow(NotFound::create);
    }

    private TrainerProfile lock(long trainerId) {
        // 사용자 행, 프로필 행 순서다.
        users.requireExisting(trainerId);
        return trainers.findForUpdate(trainerId).orElseThrow(NotFound::create);
    }

    private List<Exercise> specialtiesOf(long trainerId) {
        return trainers.findSpecialties(List.of(trainerId)).stream()
                .map(TrainerRepository.Specialty::getExercise)
                .toList();
    }

    private TrainerResponse toResponse(TrainerProfile profile, List<Exercise> specialties,
                                       CallStatusResolver.Snapshot statuses) {
        return new TrainerResponse(profile.getUserId(), profile.getName(), urls.photo(profile.getPhotoKey()),
                profile.getBio(), profile.getCertification(), specialties.stream().sorted().toList(),
                statuses.resolve(profile.getUserId(), profile.isAvailable()), profile.getCallPrice(), CALL_MINUTES,
                profile.getFeedbackPrice(), profile.getFeedbackAnswerLimit());
    }

    // 빈 IN 목록은 SQL 오류가 되므로 없는 ID를 넣는다.
    private static Set<Long> nonEmpty(Set<Long> ids) {
        return ids.isEmpty() ? Set.of(-1L) : ids;
    }

    private static byte[] read(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    record AvailabilityResponse(boolean available, CallStatus callStatus) {}

    record PhotoResponse(String photoUrl) {}
}
