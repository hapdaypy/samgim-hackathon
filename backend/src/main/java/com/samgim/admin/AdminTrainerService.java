package com.samgim.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.common.TimeIdCursor;
import com.samgim.trainer.ApprovalStatus;
import com.samgim.trainer.TrainerStatusTrigger;
import com.samgim.user.AccountStatus;
import com.samgim.user.User;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
class AdminTrainerService {
    private static final String TRAINERS = """
            SELECT u.id, u.name, u.created_at, p.application_code, p.approval_status, p.rejection_reason,
                   p.certification, p.approval_updated_at, %s AS suspended
            FROM users u
            JOIN trainer_profiles p ON p.user_id = u.id
            WHERE u.role = 'TRAINER'
            """.formatted(User.suspendedSql("u"));

    private final JdbcClient jdbc;
    private final ActiveWork activeWork;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;

    AdminTrainerService(JdbcClient jdbc, ActiveWork activeWork, AuditLog audit, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.activeWork = activeWork;
        this.audit = audit;
        this.events = events;
    }

    @Transactional(readOnly = true)
    CursorPage<AdminTrainerResponse> list(ApprovalStatus status, String code, Integer size, String cursor) {
        int limit = Cursors.resolveSize(size);
        var cursors = FilterCursor.of("trainers", status, code);
        var after = cursors.decodeTime(cursor);
        var sql = new StringBuilder(TRAINERS);
        Map<String, Object> params = new HashMap<>();
        if (status != null) {
            sql.append(" AND p.approval_status = :status");
            params.put("status", status.name());
        }
        if (code != null) {
            if (com.samgim.common.Texts.hasNul(code)) {
                throw InvalidInput.field("applicationCode", "신청 코드가 올바르지 않습니다.");
            }
            sql.append(" AND p.application_code = :code");
            params.put("code", code);
        }
        if (after != null) {
            sql.append(" AND (u.created_at, u.id) < (:time, :id)");
            params.put("time", Rows.utc(after.time()));
            params.put("id", after.id());
        }
        sql.append(" ORDER BY u.created_at DESC, u.id DESC LIMIT :limit");
        var found = jdbc.sql(sql.toString())
                .params(params)
                .param("now", Rows.utc(Rows.now()))
                .param("limit", limit + 1)
                .query((row, number) -> trainer(row))
                .list();
        return Rows.page(found, limit, last -> cursors.encode(new TimeIdCursor(last.createdAt(), last.id())));
    }

    @Transactional(readOnly = true)
    AdminTrainerResponse detail(long trainerId) {
        return jdbc.sql(TRAINERS + " AND u.id = :id")
                .param("id", trainerId)
                .param("now", Rows.utc(Rows.now()))
                .query((row, number) -> trainer(row))
                .optional()
                .orElseThrow(NotFound::create);
    }

    @Transactional
    AdminTrainerResponse decide(long adminId, long trainerId, JsonNode body) {
        Action action = AdminInput.choice(body, "action", Action.class);
        ApprovalStatus expected = AdminInput.choice(body, "expectedStatus", ApprovalStatus.class);
        String reason = null;
        if (action != Action.APPROVE) {
            reason = AdminInput.reason(body);
        } else if (body.hasNonNull("reason")) {
            throw InvalidInput.field("reason", "승인에는 사유를 보낼 수 없습니다.");
        }

        activeWork.lock(trainerId);
        // 프로필 저장·통화 받기 설정과 겹치지 않게 프로필 행도 잠근다.
        jdbc.sql("SELECT user_id FROM trainer_profiles WHERE user_id = :id FOR UPDATE")
                .param("id", trainerId)
                .query(Long.class)
                .optional();
        ApprovalStatus current = detail(trainerId).approvalStatus();
        if (current != expected || !action.allowedFrom(current)) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "지금 상태에서는 할 수 없어요. 다시 조회해 주세요.");
        }

        jdbc.sql("""
                UPDATE trainer_profiles
                SET approval_status = :status, rejection_reason = :reason,
                    approval_updated_at = :now, approval_updated_by = :adminId
                WHERE user_id = :id
                """)
                .param("status", action.result().name())
                .param("reason", reason)
                .param("now", Rows.utc(Rows.now()))
                .param("adminId", adminId)
                .param("id", trainerId)
                .update();
        if (action == Action.REVOKE) {
            activeWork.end(trainerId);
        }
        audit.record(adminId, AuditLog.Entry.user("TRAINER_" + action.name(), trainerId, current.name(),
                action.result().name(), reason));
        events.publishEvent(new TrainerStatusTrigger(trainerId));
        return detail(trainerId);
    }

    private static AdminTrainerResponse trainer(ResultSet row) throws SQLException {
        return new AdminTrainerResponse(row.getLong("id"), row.getString("name"), row.getString("application_code"),
                ApprovalStatus.valueOf(row.getString("approval_status")), row.getString("rejection_reason"),
                row.getBoolean("suspended") ? AccountStatus.SUSPENDED : AccountStatus.ACTIVE,
                row.getString("certification"), Rows.instant(row, "created_at"),
                Rows.instant(row, "approval_updated_at"));
    }

    private enum Action {
        APPROVE, REJECT, REVOKE;

        boolean allowedFrom(ApprovalStatus current) {
            return switch (this) {
                case APPROVE -> current != ApprovalStatus.APPROVED;
                case REJECT -> current == ApprovalStatus.PENDING;
                case REVOKE -> current == ApprovalStatus.APPROVED;
            };
        }

        ApprovalStatus result() {
            return this == APPROVE ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED;
        }
    }
}
