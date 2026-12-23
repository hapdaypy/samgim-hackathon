package com.samgim.call;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.samgim.inbox.InboxKind;
import com.samgim.trainer.TrainerStatusTrigger;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 운영 사유(정지·승인 취소·탈퇴)로 한 사용자의 통화 요청·배정·통화를 끝낸다. */
@Component
public class CallTermination {
    private final JdbcClient jdbc;
    private final CallRequestRepository requests;
    private final CallAssignmentRepository assignments;
    private final CallRepository calls;
    private final CallRequestService requestService;
    private final CallService callService;
    private final Matching matching;
    private final ApplicationEventPublisher events;
    private final CallReader reader;

    CallTermination(JdbcClient jdbc, CallRequestRepository requests, CallAssignmentRepository assignments,
                    CallRepository calls, CallRequestService requestService, CallService callService,
                    Matching matching, ApplicationEventPublisher events, CallReader reader) {
        this.reader = reader;
        this.jdbc = jdbc;
        this.requests = requests;
        this.assignments = assignments;
        this.calls = calls;
        this.requestService = requestService;
        this.callService = callService;
        this.matching = matching;
        this.events = events;
    }

    /** 탈퇴할 때 {@link #endAll} 전에 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> activeCalls(long userId) {
        return ids("SELECT id FROM calls WHERE (member_id = :userId OR trainer_id = :userId) "
                + "AND status IN ('CONNECTING', 'IN_PROGRESS')", userId);
    }

    /**
     * {@link #endAll} 뒤, 통화와 요청을 지우기 전에 부른다. 커밋한 뒤 상대에게 끝난 통화와 사라진 요청을 알린다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void announceRemoval(long userId, List<Long> endedCallIds) {
        for (long id : endedCallIds) {
            var call = reader.find(id).orElseThrow();
            events.publishEvent(new CallNotice.Ended(
                    call.member().id() == userId ? call.trainer().id() : call.member().id(), call));
        }
        // 탈퇴하는 회원이 보낸 요청은 받은 트레이너의 요청함에서 사라진다.
        inbox(userId, InboxKind.DIRECT_CALL, """
                SELECT id, trainer_id FROM call_requests
                WHERE member_id = :userId AND mode = 'DIRECT'
                  AND status IN ('WAITING', 'TRAINER_READY', 'ACCEPTED', 'DECLINED')
                """);
        inbox(userId, InboxKind.AUTO_CALL, """
                SELECT a.id, a.trainer_id FROM call_assignments a JOIN call_requests r ON r.id = a.call_request_id
                WHERE r.member_id = :userId AND a.status IN ('PENDING', 'ACCEPTED', 'DECLINED')
                """);
        // 탈퇴하는 트레이너와 함께 지우는 요청은 회원의 목록에서 사라진다.
        jdbc.sql("""
                SELECT r.id, r.member_id FROM call_requests r
                WHERE r.trainer_id = :userId
                   OR EXISTS (SELECT 1 FROM calls c WHERE c.call_request_id = r.id AND c.trainer_id = :userId)
                """)
                .param("userId", userId)
                .query((row, number) -> new CallNotice.MemberRemoved(row.getLong("member_id"), row.getLong("id")))
                .list()
                .forEach(events::publishEvent);
    }

    private void inbox(long userId, InboxKind kind, String sql) {
        jdbc.sql(sql)
                .param("userId", userId)
                .query((row, number) -> new CallNotice.Inbox(
                        row.getLong("trainer_id"), kind, row.getLong("id"), CallNotice.Change.REMOVED))
                .list()
                .forEach(events::publishEvent);
    }

    /**
     * CallLock과 당사자들의 사용자 행을 잠근 트랜잭션에서 부른다. 트레이너라면 새 배정을 받지 않게
     * 통화 받기를 먼저 끈다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endAll(long userId) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // 자기가 보낸 요청(회원)은 취소한다.
        for (long id : ids("SELECT id FROM call_requests WHERE member_id = :userId "
                + "AND status IN ('WAITING', 'TRAINER_READY') ORDER BY id", userId)) {
            var request = requests.findForUpdate(id).orElseThrow();
            assignments.findPendingForUpdate(id).ifPresent(this::cancel);
            requestService.cancel(request, now);
        }
        // 받은 지정 요청(트레이너)은 거절한다.
        for (long id : ids("SELECT id FROM call_requests WHERE trainer_id = :userId "
                + "AND status IN ('WAITING', 'TRAINER_READY') ORDER BY member_id, id", userId)) {
            var request = requests.findForUpdate(id).orElseThrow();
            requestService.finish(request, CallRequestStatus.DECLINED, now);
            events.publishEvent(new CallNotice.Inbox(userId, InboxKind.DIRECT_CALL, id, CallNotice.Change.REMOVED));
            events.publishEvent(new CallNotice.Member(request.memberId(), id));
            events.publishEvent(new TrainerStatusTrigger(userId));
        }
        // 받은 자동 배정은 다음 후보에게 넘긴다.
        for (long id : ids("SELECT id FROM call_assignments WHERE trainer_id = :userId AND status = 'PENDING'",
                userId)) {
            var assignment = assignments.findForUpdate(id).orElseThrow();
            var request = requests.findForUpdate(assignment.callRequestId()).orElseThrow();
            cancel(assignment);
            matching.assignNext(request, now);
            events.publishEvent(new CallNotice.Member(request.memberId(), request.id()));
        }
        for (long id : ids("SELECT id FROM calls WHERE (member_id = :userId OR trainer_id = :userId) "
                + "AND status IN ('CONNECTING', 'IN_PROGRESS') ORDER BY member_id, id", userId)) {
            callService.finish(calls.findForUpdate(id).orElseThrow(), EndReason.ADMIN_ENDED, now);
        }
        calls.flush();
    }

    private void cancel(CallAssignment assignment) {
        assignment.respond(AssignmentStatus.CANCELED, Instant.now().truncatedTo(ChronoUnit.MICROS));
        events.publishEvent(new CallNotice.Inbox(
                assignment.trainerId(), InboxKind.AUTO_CALL, assignment.id(), CallNotice.Change.REMOVED));
    }

    private List<Long> ids(String sql, long userId) {
        return jdbc.sql(sql).param("userId", userId).query(Long.class).list();
    }
}
