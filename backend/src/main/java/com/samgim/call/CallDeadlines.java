package com.samgim.call;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.LongConsumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(CallProperties.class)
class CallDeadlines {
    private static final Logger log = LoggerFactory.getLogger(CallDeadlines.class);
    private static final String ASSIGNMENTS =
            "SELECT id FROM call_assignments WHERE status = 'PENDING' AND expires_at <= :now ORDER BY id";
    private static final String REQUESTS = """
            SELECT id FROM call_requests r
            WHERE (status = 'TRAINER_READY' AND ready_expires_at <= :now)
               OR (status = 'WAITING' AND expires_at <= :now AND NOT EXISTS (
                       SELECT 1 FROM call_assignments a WHERE a.call_request_id = r.id AND a.status = 'PENDING'))
            ORDER BY id
            """;

    private final JdbcClient jdbc;
    private final AssignmentService assignments;
    private final CallRequestService requests;
    private final CallService calls;

    CallDeadlines(JdbcClient jdbc, AssignmentService assignments, CallRequestService requests, CallService calls) {
        this.jdbc = jdbc;
        this.assignments = assignments;
        this.requests = requests;
        this.calls = calls;
    }

    @Scheduled(fixedDelayString = "${app.call.sweep-interval}")
    void sweep() {
        expire(ASSIGNMENTS, assignments::expire);
        expire(REQUESTS, requests::expire);
        apply(calls.unconnectedTooLong(), calls::failUnconnected);
        apply(calls.abandoned(), calls::endAbandoned);
    }

    private void expire(String sql, LongConsumer action) {
        var due = jdbc.sql(sql)
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .list();
        apply(due, action);
    }

    private static void apply(List<Long> due, LongConsumer action) {
        for (long id : due) {
            try {
                action.accept(id);
            } catch (RuntimeException exception) {
                log.warn("기한이 지난 통화 작업을 처리하지 못했습니다: {}", id, exception);
            }
        }
    }
}
