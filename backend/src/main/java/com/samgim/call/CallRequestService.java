package com.samgim.call;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.samgim.analysis.AnalysisDirectory;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.common.TimeIdCursor;
import com.samgim.inbox.InboxItem;
import com.samgim.inbox.InboxKind;
import com.samgim.inbox.InboxReader;
import com.samgim.trainer.TrainerDirectory;
import com.samgim.trainer.TrainerStatusTrigger;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CallRequestService {
    private final CallRequestRepository requests;
    private final CallAssignmentRepository assignments;
    private final CallLock lock;
    private final CallProperties properties;
    private final Matching matching;
    private final CallStarter starter;
    private final CallRequestReader reader;
    private final InboxReader inbox;
    private final TrainerDirectory trainers;
    private final AnalysisDirectory analyses;
    private final ApplicationEventPublisher events;

    CallRequestService(CallRequestRepository requests, CallAssignmentRepository assignments, CallLock lock,
                       CallProperties properties, Matching matching, CallStarter starter, CallRequestReader reader,
                       InboxReader inbox, TrainerDirectory trainers, AnalysisDirectory analyses,
                       ApplicationEventPublisher events) {
        this.requests = requests;
        this.assignments = assignments;
        this.lock = lock;
        this.properties = properties;
        this.matching = matching;
        this.starter = starter;
        this.reader = reader;
        this.inbox = inbox;
        this.trainers = trainers;
        this.analyses = analyses;
        this.events = events;
    }

    /** body는 검사를 마친 요청이다. */
    @Transactional
    CallRequestResponse create(long memberId, CreateCallRequest body) {
        lock.acquire();
        boolean direct = body.mode() == CallMode.DIRECT;
        if (direct && !trainers.exists(body.trainerId())) {
            throw NotFound.create();
        }
        if (body.analysisId() != null && !analyses.isOwnedBy(body.analysisId(), memberId)) {
            throw InvalidInput.field("analysisId", "첨부할 수 없는 측정 결과입니다.");
        }
        boolean open = direct
                ? requests.existsByMemberIdAndTrainerIdAndStatusIn(memberId, body.trainerId(), CallRequestStatus.OPEN)
                : requests.existsByMemberIdAndModeAndStatusIn(memberId, CallMode.AUTO, CallRequestStatus.OPEN);
        if (open) {
            throw CallErrors.requestAlreadyOpen();
        }
        if (!direct && starter.isMemberInCall(memberId)) {
            throw CallErrors.callAlreadyActive();
        }

        Instant now = now();
        var lifetime = direct ? properties.directLifetime() : properties.autoTimeout();
        var request = requests.saveAndFlush(new CallRequest(memberId, body, now, lifetime));
        if (direct) {
            notifyTrainer(request, CallNotice.Change.CREATED);
        } else {
            matching.assignNext(request, now);
        }
        notifyMember(request);
        return read(request);
    }

    @Transactional(readOnly = true)
    CursorPage<CallRequestResponse> list(long memberId, String status, Integer size, String cursor) {
        int limit = Cursors.resolveSize(size);
        CallRequestStatus filter = parseStatus(status);
        var after = cursor == null ? null : TimeIdCursor.decode(cursor);
        var found = reader.list(memberId, filter, after, limit + 1);
        if (found.size() <= limit) {
            return new CursorPage<>(found, null);
        }
        var page = found.subList(0, limit);
        var last = page.getLast();
        return new CursorPage<>(page, new TimeIdCursor(last.requestedAt(), last.id()).encode());
    }

    @Transactional(readOnly = true)
    CallRequestResponse detail(long userId, long requestId) {
        var request = requests.findById(requestId).orElseThrow(NotFound::create);
        requireMember(request, userId);
        return read(request);
    }

    @Transactional
    CallRequestResponse cancel(long userId, long requestId) {
        lock.acquire();
        var request = lockRequest(requestId);
        requireMember(request, userId);
        requireOpen(request);
        cancel(request, now());
        return read(request);
    }

    @Transactional
    CallRequestResponse accept(long userId, long requestId) {
        lock.acquire();
        var request = lockRequest(requestId);
        requireMember(request, userId);
        Instant now = now();
        if (request.status() != CallRequestStatus.TRAINER_READY || !now.isBefore(request.readyExpiresAt())) {
            throw CallErrors.invalidState();
        }
        if (starter.isMemberInCall(userId)) {
            throw CallErrors.callAlreadyActive();
        }
        if (starter.isTrainerInCall(request.trainerId())) {
            throw CallErrors.trainerBusy();
        }
        starter.start(request, request.trainerId(), now);
        notifyTrainer(request, CallNotice.Change.UPDATED);
        notifyMember(request);
        requests.findAutoForUpdate(userId, CallRequestStatus.OPEN).ifPresent(auto -> cancel(auto, now));
        return read(request);
    }

    @Transactional
    InboxItem ready(long userId, long requestId) {
        lock.acquire();
        var request = lockRequest(requestId);
        requireTrainer(request, userId);
        Instant now = now();
        if (request.status() != CallRequestStatus.WAITING || !now.isBefore(request.expiresAt())) {
            throw CallErrors.invalidState();
        }
        if (starter.isMemberInCall(request.memberId())) {
            throw CallErrors.callAlreadyActive();
        }
        if (starter.isTrainerInCall(userId)
                || requests.existsByTrainerIdAndStatus(userId, CallRequestStatus.TRAINER_READY)
                || assignments.existsByTrainerIdAndStatus(userId, AssignmentStatus.PENDING)) {
            throw CallErrors.trainerBusy();
        }
        request.ready(now, properties.readyTimeout());
        notifyTrainer(request, CallNotice.Change.UPDATED);
        notifyMember(request);
        events.publishEvent(new TrainerStatusTrigger(userId));
        return inboxItem(userId, requestId);
    }

    @Transactional
    InboxItem decline(long userId, long requestId) {
        lock.acquire();
        var request = lockRequest(requestId);
        requireTrainer(request, userId);
        requireOpen(request);
        boolean wasReady = request.status() == CallRequestStatus.TRAINER_READY;
        request.finish(CallRequestStatus.DECLINED, now());
        notifyTrainer(request, CallNotice.Change.UPDATED);
        notifyMember(request);
        if (wasReady) {
            events.publishEvent(new TrainerStatusTrigger(userId));
        }
        return inboxItem(userId, requestId);
    }

    /** 기한이 지난 요청을 정리한다. 잠근 뒤 다시 확인하므로 이미 바뀐 요청은 그대로 둔다. */
    @Transactional
    void expire(long requestId) {
        lock.acquire();
        var request = lockRequest(requestId);
        Instant now = now();
        boolean expired = !now.isBefore(request.expiresAt());
        if (request.status() == CallRequestStatus.TRAINER_READY) {
            if (now.isBefore(request.readyExpiresAt())) {
                return;
            }
            if (expired) {
                request.finish(CallRequestStatus.EXPIRED, now);
                notifyTrainer(request, CallNotice.Change.REMOVED);
            } else {
                request.waitAgain();
                notifyTrainer(request, CallNotice.Change.UPDATED);
            }
            notifyMember(request);
            events.publishEvent(new TrainerStatusTrigger(request.trainerId()));
        } else if (request.status() == CallRequestStatus.WAITING && expired) {
            if (request.isDirect()) {
                request.finish(CallRequestStatus.EXPIRED, now);
                notifyTrainer(request, CallNotice.Change.REMOVED);
            } else if (assignments.findPendingForUpdate(requestId).isEmpty()) {
                request.finish(CallRequestStatus.TIMED_OUT, now);
            } else {
                return;
            }
            notifyMember(request);
        }
    }

    private void cancel(CallRequest request, Instant now) {
        boolean wasReady = request.status() == CallRequestStatus.TRAINER_READY;
        request.finish(CallRequestStatus.CANCELED, now);
        if (request.isDirect()) {
            notifyTrainer(request, CallNotice.Change.REMOVED);
        } else {
            assignments.findPendingForUpdate(request.id()).ifPresent(assignment -> {
                assignment.close(AssignmentStatus.CANCELED);
                events.publishEvent(new CallNotice.Inbox(
                        assignment.trainerId(), InboxKind.AUTO_CALL, assignment.id(), CallNotice.Change.REMOVED));
            });
        }
        notifyMember(request);
        if (wasReady) {
            events.publishEvent(new TrainerStatusTrigger(request.trainerId()));
        }
    }

    private void notifyTrainer(CallRequest request, CallNotice.Change change) {
        events.publishEvent(new CallNotice.Inbox(request.trainerId(), InboxKind.DIRECT_CALL, request.id(), change));
    }

    private void notifyMember(CallRequest request) {
        events.publishEvent(new CallNotice.Member(request.memberId(), request.id()));
    }

    private CallRequest lockRequest(long requestId) {
        return requests.findForUpdate(requestId).orElseThrow(NotFound::create);
    }

    private CallRequestResponse read(CallRequest request) {
        requests.flush();
        return reader.find(request.id()).orElseThrow(NotFound::create);
    }

    private InboxItem inboxItem(long trainerId, long requestId) {
        requests.flush();
        return inbox.find(trainerId, InboxKind.DIRECT_CALL, requestId).orElseThrow(NotFound::create);
    }

    private static void requireMember(CallRequest request, long userId) {
        if (request.memberId() != userId) {
            throw request.isFor(userId) ? CallErrors.forbidden() : NotFound.create();
        }
    }

    private static void requireTrainer(CallRequest request, long userId) {
        if (!request.isFor(userId)) {
            throw request.memberId() == userId ? CallErrors.forbidden() : NotFound.create();
        }
    }

    private static void requireOpen(CallRequest request) {
        if (!request.status().isOpen()) {
            throw CallErrors.invalidState();
        }
    }

    private static CallRequestStatus parseStatus(String status) {
        if (status == null) {
            return null;
        }
        try {
            return CallRequestStatus.valueOf(status);
        } catch (IllegalArgumentException exception) {
            throw InvalidInput.field("status", "올바른 상태를 입력해 주세요.");
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
