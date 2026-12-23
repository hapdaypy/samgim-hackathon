package com.samgim.trainer;

import java.util.List;

import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.Exercise;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

@Service
@Transactional(readOnly = true)
class TrainerService {
    private final TrainerRepository trainers;
    private final CallStatusResolver callStatuses;

    TrainerService(TrainerRepository trainers, CallStatusResolver callStatuses) {
        this.trainers = trainers;
        this.callStatuses = callStatuses;
    }

    CursorPage<TrainerResponse> list(Exercise exercise, CallStatus callStatus, Integer size, String cursor) {
        int limit = Cursors.resolveSize(size);
        long afterId = cursor == null ? 0 : decodeId(cursor);
        List<Boolean> availability = callStatuses.availabilityFor(callStatus);
        if (availability.isEmpty()) {
            return new CursorPage<>(List.of(), null);
        }

        var profiles = trainers.findPage(afterId, availability, exercise, PageRequest.of(0, limit + 1));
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
                .map(profile -> toResponse(profile, specialties.getOrDefault(profile.getUserId(), List.of())))
                .toList();
        String nextCursor = hasNextPage ? Cursors.encode(Long.toString(items.getLast().id())) : null;
        return new CursorPage<>(items, nextCursor);
    }

    TrainerResponse detail(long trainerId) {
        var profile = findTrainer(trainerId);
        var specialties = trainers.findSpecialties(List.of(trainerId)).stream()
                .map(TrainerRepository.Specialty::getExercise)
                .toList();
        return toResponse(profile, specialties);
    }

    @Transactional
    AvailabilityResponse updateAvailability(long trainerId, boolean available) {
        var profile = findTrainer(trainerId);
        profile.setAvailable(available);
        return new AvailabilityResponse(available, callStatuses.resolve(available));
    }

    private TrainerProfile findTrainer(long trainerId) {
        return trainers.findTrainer(trainerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 대상을 찾을 수 없습니다."));
    }

    private TrainerResponse toResponse(TrainerProfile profile, List<Exercise> specialties) {
        return new TrainerResponse(profile.getUserId(), profile.getName(), profile.getBio(),
                specialties.stream().sorted().toList(), callStatuses.resolve(profile.isAvailable()));
    }

    private static long decodeId(String cursor) {
        String value = Cursors.decode(cursor);
        try {
            long id = Long.parseLong(value);
            if (id > 0 && Long.toString(id).equals(value)) {
                return id;
            }
        } catch (NumberFormatException exception) {
            throw invalidCursor();
        }
        throw invalidCursor();
    }

    private static ApiException invalidCursor() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "커서 형식이 올바르지 않습니다.");
    }

    record AvailabilityResponse(boolean available, CallStatus callStatus) {}
}
