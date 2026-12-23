package com.samgim.call;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import com.samgim.credit.CreditLedger;
import com.samgim.inbox.InboxKind;
import com.samgim.realtime.Connections;
import com.samgim.user.User;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class Matching {
    private static final String CANDIDATE = """
            SELECT p.user_id, p.call_price FROM trainer_profiles p
            JOIN users u ON u.id = p.user_id
            WHERE u.role = 'TRAINER' AND p.is_available AND p.user_id IN (:online)
              AND p.call_price <= :maxPrice
              AND p.approval_status = 'APPROVED' AND NOT """ + User.suspendedSql("u") + """
              AND NOT EXISTS (SELECT 1 FROM calls c
                              WHERE c.trainer_id = p.user_id AND c.status IN ('CONNECTING', 'IN_PROGRESS'))
              AND NOT EXISTS (SELECT 1 FROM call_requests r
                              WHERE r.trainer_id = p.user_id AND r.status = 'TRAINER_READY')
              AND NOT EXISTS (SELECT 1 FROM call_assignments a
                              WHERE a.trainer_id = p.user_id
                                AND (a.status = 'PENDING' OR a.call_request_id = :requestId))
            """;

    private final CallAssignmentRepository assignments;
    private final CallProperties properties;
    private final Connections connections;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final CreditLedger credits;

    Matching(CallAssignmentRepository assignments, CallProperties properties, Connections connections,
             JdbcClient jdbc, ApplicationEventPublisher events, CreditLedger credits) {
        this.assignments = assignments;
        this.properties = properties;
        this.connections = connections;
        this.jdbc = jdbc;
        this.events = events;
        this.credits = credits;
    }

    /** 배정할 트레이너가 없으면 TIMED_OUT으로 끝내고 false를 돌려준다. */
    boolean assignNext(CallRequest request, Instant now) {
        // 이전 배정의 변경이 DB에 있어야 후보 조회와 부분 UNIQUE 인덱스가 맞는다.
        assignments.flush();
        var candidate = now.isBefore(request.expiresAt()) ? candidate(request) : Optional.<Candidate>empty();
        if (candidate.isEmpty()) {
            request.finish(CallRequestStatus.TIMED_OUT, now);
            credits.syncCall(request.id());
            return false;
        }
        Instant deadline = now.plus(properties.assignmentTimeout());
        Instant expiresAt = deadline.isBefore(request.expiresAt()) ? deadline : request.expiresAt();
        var assignment = assignments.saveAndFlush(
                new CallAssignment(request.id(), candidate.get().trainerId(), candidate.get().price(), now,
                        expiresAt));
        events.publishEvent(new CallNotice.Inbox(
                assignment.trainerId(), InboxKind.AUTO_CALL, assignment.id(), CallNotice.Change.CREATED));
        return true;
    }

    private Optional<Candidate> candidate(CallRequest request) {
        Set<Long> online = connections.onlineUserIds();
        if (online.isEmpty()) {
            return Optional.empty();
        }
        String sql = CANDIDATE + (request.exercise() == null ? "" : """
                  AND EXISTS (SELECT 1 FROM trainer_specialties s
                              WHERE s.user_id = p.user_id AND s.exercise = :exercise)
                """) + "ORDER BY p.user_id LIMIT 1 FOR SHARE OF p";
        var statement = jdbc.sql(sql).param("online", online).param("requestId", request.id())
                .param("maxPrice", request.maxPrice())
                .param("now", Instant.now().atOffset(ZoneOffset.UTC));
        if (request.exercise() != null) {
            statement = statement.param("exercise", request.exercise().name());
        }
        return statement
                .query((row, number) -> new Candidate(row.getLong("user_id"), row.getInt("call_price")))
                .optional();
    }

    private record Candidate(long trainerId, int price) {}
}
