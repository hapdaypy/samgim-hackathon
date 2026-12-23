package com.samgim.admin;

import java.time.Duration;
import java.time.Instant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class AdminSweeper {
    private static final Duration RETENTION = Duration.ofDays(90);

    private final JdbcClient jdbc;

    AdminSweeper(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 기한이 지난 정지의 저장된 상태를 바꾼다. 자동 해제는 감사 로그를 남기지 않는다. */
    @Scheduled(fixedDelayString = "${app.admin.release-interval:1m}")
    void releaseExpiredSuspensions() {
        jdbc.sql("""
                UPDATE users SET account_status = 'ACTIVE', suspended_at = NULL, suspended_until = NULL,
                                 suspension_reason = NULL
                WHERE account_status = 'SUSPENDED' AND suspended_until <= :now
                """)
                .param("now", Rows.utc(Rows.now()))
                .update();
    }

    @Scheduled(fixedDelayString = "${app.admin.purge-interval:24h}")
    void purgeExpired() {
        Instant now = Rows.now();
        jdbc.sql("DELETE FROM admin_audit_logs WHERE created_at < :before")
                .param("before", Rows.utc(now.minus(RETENTION)))
                .update();
        jdbc.sql("DELETE FROM reports WHERE target_withdrawn_at < :before")
                .param("before", Rows.utc(now.minus(RETENTION)))
                .update();
        jdbc.sql("DELETE FROM signup_bans WHERE expires_at <= :now")
                .param("now", Rows.utc(now))
                .update();
    }
}
