package com.samgim.chat;

import java.time.Instant;
import java.time.ZoneOffset;

import com.samgim.inbox.InboxReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ThreadExpiry {
    private static final Logger log = LoggerFactory.getLogger(ThreadExpiry.class);

    private final JdbcClient jdbc;
    private final ThreadService threads;

    ThreadExpiry(JdbcClient jdbc, ThreadService threads) {
        this.jdbc = jdbc;
        this.threads = threads;
    }

    @Scheduled(fixedDelayString = "${app.call.sweep-interval}")
    void sweep() {
        var due = jdbc.sql("""
                SELECT id FROM feedback_threads WHERE status = 'REQUESTED' AND created_at <= :until ORDER BY id
                """)
                .param("until", Instant.now().minus(InboxReader.FEEDBACK_REQUEST_LIFETIME).atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .list();
        for (long id : due) {
            try {
                threads.expire(id);
            } catch (RuntimeException exception) {
                log.warn("기한이 지난 대화를 만료하지 못했습니다: {}", id, exception);
            }
        }
    }
}
