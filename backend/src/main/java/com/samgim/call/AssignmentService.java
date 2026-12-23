package com.samgim.call;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.samgim.common.CallLock;
import com.samgim.common.NotFound;
import com.samgim.credit.CreditLedger;
import com.samgim.inbox.InboxItem;
import com.samgim.inbox.InboxKind;
import com.samgim.inbox.InboxReader;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AssignmentService {
    private final CallAssignmentRepository assignments;
    private final CallRequestRepository requests;
    private final CallLock lock;
    private final Matching matching;
    private final CallStarter starter;
    private final InboxReader inbox;
    private final ApplicationEventPublisher events;
    private final CallUserLocks parties;
    private final CreditLedger credits;

    AssignmentService(CallAssignmentRepository assignments, CallRequestRepository requests, CallLock lock,
                      Matching matching, CallStarter starter, InboxReader inbox, ApplicationEventPublisher events,
                      CallUserLocks parties, CreditLedger credits) {
        this.assignments = assignments;
        this.requests = requests;
        this.lock = lock;
        this.matching = matching;
        this.starter = starter;
        this.inbox = inbox;
        this.events = events;
        this.parties = parties;
        this.credits = credits;
    }

    @Transactional
    InboxItem accept(long trainerId, long assignmentId) {
        lock.acquire();
        parties.assignment(assignmentId);
        var assignment = lockOwn(trainerId, assignmentId);
        var request = lockRequest(assignment);
        Instant now = now();
        requireAnswerable(assignment, now);
        if (request.status() != CallRequestStatus.WAITING) {
            throw CallErrors.invalidState();
        }
        if (starter.isMemberInCall(request.memberId())) {
            throw CallErrors.callAlreadyActive();
        }
        if (starter.isTrainerInCall(trainerId)
                || requests.existsByTrainerIdAndStatus(trainerId, CallRequestStatus.TRAINER_READY)) {
            throw CallErrors.trainerBusy();
        }
        assignment.respond(AssignmentStatus.ACCEPTED, now);
        starter.start(request, trainerId, now);
        credits.matched(request.id(), trainerId, assignment.credits());
        notifyTrainer(assignment, CallNotice.Change.UPDATED);
        notifyMember(request);
        return inboxItem(assignment);
    }

    @Transactional
    InboxItem decline(long trainerId, long assignmentId) {
        lock.acquire();
        parties.assignment(assignmentId);
        var assignment = lockOwn(trainerId, assignmentId);
        var request = lockRequest(assignment);
        Instant now = now();
        requireAnswerable(assignment, now);
        assignment.respond(AssignmentStatus.DECLINED, now);
        notifyTrainer(assignment, CallNotice.Change.UPDATED);
        matching.assignNext(request, now);
        notifyMember(request);
        return inboxItem(assignment);
    }

    /** 응답 시간이 지난 배정을 다음 트레이너에게 넘긴다. */
    @Transactional
    void expire(long assignmentId) {
        lock.acquire();
        parties.assignment(assignmentId);
        var assignment = assignments.findForUpdate(assignmentId).orElseThrow(NotFound::create);
        Instant now = now();
        if (assignment.status() != AssignmentStatus.PENDING || now.isBefore(assignment.expiresAt())) {
            return;
        }
        var request = lockRequest(assignment);
        assignment.close(AssignmentStatus.TIMED_OUT);
        notifyTrainer(assignment, CallNotice.Change.REMOVED);
        matching.assignNext(request, now);
        notifyMember(request);
    }

    private CallAssignment lockOwn(long trainerId, long assignmentId) {
        return assignments.findForUpdate(assignmentId)
                .filter(assignment -> assignment.trainerId() == trainerId)
                .orElseThrow(NotFound::create);
    }

    private CallRequest lockRequest(CallAssignment assignment) {
        return requests.findForUpdate(assignment.callRequestId()).orElseThrow(NotFound::create);
    }

    private void notifyTrainer(CallAssignment assignment, CallNotice.Change change) {
        events.publishEvent(new CallNotice.Inbox(
                assignment.trainerId(), InboxKind.AUTO_CALL, assignment.id(), change));
    }

    private void notifyMember(CallRequest request) {
        events.publishEvent(new CallNotice.Member(request.memberId(), request.id()));
    }

    private InboxItem inboxItem(CallAssignment assignment) {
        assignments.flush();
        return inbox.find(assignment.trainerId(), InboxKind.AUTO_CALL, assignment.id())
                .orElseThrow(NotFound::create);
    }

    private static void requireAnswerable(CallAssignment assignment, Instant now) {
        if (assignment.status() != AssignmentStatus.PENDING || !now.isBefore(assignment.expiresAt())) {
            throw CallErrors.invalidState();
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
