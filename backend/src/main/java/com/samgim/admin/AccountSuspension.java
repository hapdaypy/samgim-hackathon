package com.samgim.admin;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.samgim.auth.AuthSessions;
import com.samgim.trainer.TrainerStatusTrigger;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class AccountSuspension {
    private final JdbcClient jdbc;
    private final AuthSessions sessions;
    private final ActiveWork activeWork;
    private final ApplicationEventPublisher events;

    AccountSuspension(JdbcClient jdbc, AuthSessions sessions, ActiveWork activeWork,
                      ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.sessions = sessions;
        this.activeWork = activeWork;
        this.events = events;
    }

    /** {@link ActiveWork#lock}으로 잠근 트랜잭션에서 부른다. days가 null이면 풀 때까지다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void suspend(long userId, Integer days, String reason) {
        Instant now = Rows.now();
        jdbc.sql("""
                UPDATE users SET account_status = 'SUSPENDED', suspended_at = :now, suspended_until = :until,
                                 suspension_reason = :reason
                WHERE id = :id AND role <> 'ADMIN'
                """)
                .param("now", Rows.utc(now))
                .param("until", Rows.utc(days == null ? null : now.plus(days, ChronoUnit.DAYS)),
                        java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("reason", reason)
                .param("id", userId)
                .update();
        sessions.deleteAll(userId);
        activeWork.end(userId);
        events.publishEvent(new TrainerStatusTrigger(userId));
    }
}
