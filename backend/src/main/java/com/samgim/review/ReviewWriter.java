package com.samgim.review;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 리뷰가 없으면 만들고 있으면 바꾼다. 부르는 쪽이 대화나 통화 행을 잠그고 권한과 상태를 검사한다. */
@Component
public class ReviewWriter {
    private final JdbcClient jdbc;

    ReviewWriter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void saveForThread(long threadId, ReviewRequest review) {
        save("thread_id", threadId, review);
    }

    public void saveForCall(long callId, ReviewRequest review) {
        save("call_id", callId, review);
    }

    private void save(String target, long targetId, ReviewRequest review) {
        jdbc.sql("""
                INSERT INTO reviews (%1$s, rating, text, created_at, updated_at)
                VALUES (:targetId, :rating, :text, :now, :now)
                ON CONFLICT (%1$s) DO UPDATE
                SET rating = excluded.rating, text = excluded.text, updated_at = excluded.updated_at
                """.formatted(target))
                .param("targetId", targetId)
                .param("rating", review.rating())
                .param("text", review.text())
                .param("now", Instant.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC))
                .update();
    }
}
