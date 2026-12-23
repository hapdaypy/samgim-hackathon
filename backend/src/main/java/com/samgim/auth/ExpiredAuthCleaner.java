package com.samgim.auth;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 만료된 세션, 갱신 토큰, 인증 기록, 카카오 티켓을 하루에 한 번 지운다. */
@Component
class ExpiredAuthCleaner {
    private final JdbcClient jdbc;

    ExpiredAuthCleaner(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(initialDelayString = "${app.cleanup.purge-initial-delay}", fixedDelayString = "P1D")
    void clean() {
        Instant now = Instant.now();
        List.of(
                // 갱신 토큰은 세션과 함께 지워진다.
                "DELETE FROM auth_sessions WHERE expires_at <= :now",
                "DELETE FROM refresh_tokens WHERE expires_at <= :now",
                // 최근 1시간의 행은 보내기 횟수를 세는 데 쓴다.
                """
                DELETE FROM email_verifications
                WHERE expires_at <= :now AND (token_expires_at IS NULL OR token_expires_at <= :now)
                  AND created_at <= :hourAgo
                """,
                "DELETE FROM kakao_tickets WHERE expires_at <= :now")
                .forEach(sql -> jdbc.sql(sql)
                        .param("now", now.atOffset(ZoneOffset.UTC))
                        .param("hourAgo", now.minus(Duration.ofHours(1)).atOffset(ZoneOffset.UTC))
                        .update());
    }
}
