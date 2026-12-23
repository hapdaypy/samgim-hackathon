package com.samgim.report;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import com.samgim.common.ApiException;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.user.UserLocks;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReportService {
    private final JdbcClient jdbc;

    private final UserLocks users;

    ReportService(JdbcClient jdbc, UserLocks users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    @Transactional
    Result create(long reporterId, CreateReportRequest request) {
        long targetId = request.targetUserId();
        // 같은 신고의 동시 요청, 탈퇴·정지와 차례로 처리되게 양쪽 사용자를 ID 순서로 잠근다.
        users.lock(reporterId, targetId);
        String column = request.threadId() != null ? "thread_id" : "call_id";
        long sourceId = request.threadId() != null ? request.threadId() : request.callId();
        var source = jdbc.sql("""
                SELECT %s AS connected, u.role AS target_role
                FROM %s s JOIN users u ON u.id = :targetId
                WHERE s.id = :id AND (s.member_id = :reporterId AND s.trainer_id = :targetId
                                   OR s.trainer_id = :reporterId AND s.member_id = :targetId)
                FOR SHARE OF s
                """.formatted(request.threadId() != null ? "true" : "s.connected_at IS NOT NULL",
                request.threadId() != null ? "feedback_threads" : "calls"))
                .param("id", sourceId)
                .param("reporterId", reporterId)
                .param("targetId", targetId)
                .query((row, number) -> new Source(row.getBoolean("connected"), row.getString("target_role")))
                .optional()
                .orElseThrow(NotFound::create);
        if (!source.connected()) {
            throw new ApiException(HttpStatus.CONFLICT, "REPORT_NOT_ALLOWED", "연결된 통화만 신고할 수 있어요.");
        }
        var reason = ReportReason.from(request.reason());
        if (reason.trainerOnly() && !source.targetRole().equals("TRAINER")) {
            throw InvalidInput.field("reason", "트레이너에게만 쓸 수 있는 사유입니다.");
        }

        var previous = jdbc.sql("""
                SELECT id, status, created_at, reason, description FROM reports
                WHERE reporter_id = :reporterId AND target_user_id = :targetId AND %s = :sourceId
                """.formatted(column))
                .param("reporterId", reporterId)
                .param("targetId", targetId)
                .param("sourceId", sourceId)
                .query((row, number) -> new Previous(
                        new Receipt(row.getLong("id"), row.getString("status"),
                                row.getObject("created_at", OffsetDateTime.class).toInstant()),
                        row.getString("reason"), row.getString("description")))
                .optional()
                .orElse(null);
        if (previous != null) {
            if (!previous.reason().equals(request.reason())
                    || !Objects.equals(previous.description(), request.description())) {
                throw new ApiException(HttpStatus.CONFLICT, "REPORT_ALREADY_EXISTS", "이미 신고했어요.");
            }
            return new Result(previous.receipt(), false);
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        long id = jdbc.sql("""
                INSERT INTO reports (reporter_id, target_user_id, %s, reason, description, status, created_at)
                VALUES (:reporterId, :targetId, :sourceId, :reason, :description, 'OPEN', :now)
                RETURNING id
                """.formatted(column))
                .param("reporterId", reporterId)
                .param("targetId", targetId)
                .param("sourceId", sourceId)
                .param("reason", request.reason())
                .param("description", request.description())
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .single();
        return new Result(new Receipt(id, "OPEN", now), true);
    }

    record Receipt(long id, String status, Instant createdAt) {}

    record Result(Receipt receipt, boolean created) {}

    private record Source(boolean connected, String targetRole) {}

    private record Previous(Receipt receipt, String reason, String description) {}
}
