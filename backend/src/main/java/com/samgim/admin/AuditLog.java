package com.samgim.admin;

import java.time.Instant;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 변경과 함께 커밋되거나 함께 사라지게, 호출한 트랜잭션 안에서만 남긴다. */
@Component
class AuditLog {
    private final JdbcClient jdbc;

    AuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void record(long actorId, Entry entry) {
        jdbc.sql("""
                INSERT INTO admin_audit_logs (actor_id, action, target_type, target_id, before_state, after_state,
                                              reason, result, created_at)
                VALUES (:actorId, :action, :targetType, :targetId, :before, :after, :reason, :result, :now)
                """)
                .param("actorId", actorId)
                .param("action", entry.action())
                .param("targetType", entry.targetType())
                .param("targetId", entry.targetId())
                .param("before", entry.before())
                .param("after", entry.after())
                .param("reason", entry.reason())
                .param("result", entry.result())
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .update();
    }

    record Entry(String action, String targetType, Long targetId, String before, String after, String reason,
                 String result) {
        static Entry user(String action, long userId, String before, String after, String reason) {
            return new Entry(action, "USER", userId, before, after, reason, "SUCCESS");
        }

        static Entry report(String action, long reportId, String before, String after, String reason) {
            return new Entry(action, "REPORT", reportId, before, after, reason, "SUCCESS");
        }
    }
}
