package com.samgim.auth;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import com.samgim.common.ApiException;
import com.samgim.common.JwtTokenProvider;
import com.samgim.common.Role;
import com.samgim.realtime.SessionsEnded;
import com.samgim.user.User;
import com.samgim.user.UserRepository;
import com.samgim.user.UserResponse;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 기기별 로그인 세션. 갱신 토큰은 원문을 저장하지 않고 SHA-256 해시만 둔다. */
@Component
public class AuthSessions {
    private static final Duration LIFETIME = Duration.ofDays(90);
    private static final Duration ADMIN_LIFETIME = Duration.ofHours(8);
    private static final Duration REUSE_GRACE = Duration.ofSeconds(60);

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final JwtTokenProvider tokens;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;

    AuthSessions(JdbcClient jdbc, UserRepository users, JwtTokenProvider tokens,
                 PlatformTransactionManager transactionManager, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.users = users;
        this.tokens = tokens;
        this.transaction = new TransactionTemplate(transactionManager);
        this.events = events;
    }

    /**
     * 세션을 만들고 로그인 응답을 돌려준다. user는 호출한 트랜잭션에서 잠갔거나 새로 저장한 것이어야 한다.
     * 정지된 계정이면 403 ACCOUNT_SUSPENDED다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LoginResponse open(User user) {
        Instant now = now();
        user.requireNotSuspended(now);
        UUID sessionId = UUID.randomUUID();
        Instant expiresAt = now.plus(user.getRole() == Role.ADMIN ? ADMIN_LIFETIME : LIFETIME);
        jdbc.sql("""
                INSERT INTO auth_sessions (id, user_id, created_at, expires_at)
                VALUES (:id, :userId, :createdAt, :expiresAt)
                """)
                .param("id", sessionId)
                .param("userId", user.getId())
                .param("createdAt", utc(now))
                .param("expiresAt", utc(expiresAt))
                .update();
        return issue(user, sessionId, expiresAt, null);
    }

    /** 세션 하나를 지운다. 커밋한 뒤 그 세션의 WebSocket이 4401로 끊긴다. */
    @Transactional
    public void delete(UUID sessionId) {
        ended(jdbc.sql("DELETE FROM auth_sessions WHERE id = :id RETURNING id")
                .param("id", sessionId)
                .query(UUID.class)
                .set());
    }

    /** 사용자의 모든 세션을 지운다. 로그인과 겹치지 않게 사용자 행을 잠근 트랜잭션에서 부른다. */
    @Transactional
    public void deleteAll(long userId) {
        ended(jdbc.sql("DELETE FROM auth_sessions WHERE user_id = :userId RETURNING id")
                .param("userId", userId)
                .query(UUID.class)
                .set());
    }

    @Transactional
    void logout(String refreshToken) {
        jdbc.sql("SELECT session_id FROM refresh_tokens WHERE token_hash = :hash")
                .param("hash", SecretValues.hash(refreshToken))
                .query(UUID.class)
                .optional()
                .ifPresent(this::delete);
    }

    LoginResponse refresh(String refreshToken) {
        // 재사용을 발견해 세션을 지운 것은 커밋해야 하므로 트랜잭션 밖에서 던진다.
        LoginResponse response = transaction.execute(status -> rotate(SecretValues.hash(refreshToken)));
        if (response == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "다시 로그인해 주세요.");
        }
        return response;
    }

    /** 받아 주지 않으면 null. */
    private LoginResponse rotate(String tokenHash) {
        var sessionId = jdbc.sql("SELECT session_id FROM refresh_tokens WHERE token_hash = :hash")
                .param("hash", tokenHash)
                .query(UUID.class)
                .optional()
                .orElse(null);
        if (sessionId == null) {
            return null;
        }
        // 세션 행을 잠근 뒤에 토큰을 다시 읽어야 형제끼리의 갱신이 차례로 처리된다. 여기서 사용자 행은 잠그지 않는다.
        var session = jdbc.sql("SELECT user_id, expires_at FROM auth_sessions WHERE id = :id FOR UPDATE")
                .param("id", sessionId)
                .query((row, number) -> new Session(row.getLong("user_id"), instant(row.getObject("expires_at",
                        OffsetDateTime.class))))
                .optional()
                .orElse(null);
        if (session == null) {
            return null;
        }
        var token = jdbc.sql("""
                SELECT parent_hash, used_at, revoked_at, expires_at FROM refresh_tokens WHERE token_hash = :hash
                """)
                .param("hash", tokenHash)
                .query((row, number) -> new Token(row.getString("parent_hash"),
                        instant(row.getObject("used_at", OffsetDateTime.class)),
                        instant(row.getObject("revoked_at", OffsetDateTime.class)),
                        instant(row.getObject("expires_at", OffsetDateTime.class))))
                .single();
        Instant now = now();
        if (token.revokedAt() != null
                || token.usedAt() != null && !now.isBefore(token.usedAt().plus(REUSE_GRACE))) {
            delete(sessionId);
            return null;
        }
        var user = users.findById(session.userId()).orElseThrow();
        if (!token.expiresAt().isAfter(now) || !session.expiresAt().isAfter(now) || user.isSuspended(now)) {
            return null;
        }

        jdbc.sql("UPDATE refresh_tokens SET used_at = :now WHERE token_hash = :hash AND used_at IS NULL")
                .param("now", utc(now))
                .param("hash", tokenHash)
                .update();
        if (token.parentHash() != null) {
            // 이 갈래를 골랐으므로 형제와 부모는 더 쓸 수 없다.
            jdbc.sql("""
                    UPDATE refresh_tokens SET revoked_at = :now
                    WHERE session_id = :sessionId AND revoked_at IS NULL AND token_hash <> :hash
                      AND (parent_hash = :parent OR token_hash = :parent)
                    """)
                    .param("now", utc(now))
                    .param("sessionId", sessionId)
                    .param("hash", tokenHash)
                    .param("parent", token.parentHash())
                    .update();
        }

        Instant expiresAt = session.expiresAt();
        if (user.getRole() != Role.ADMIN) {
            expiresAt = now.plus(LIFETIME);
            jdbc.sql("UPDATE auth_sessions SET expires_at = :expiresAt WHERE id = :id")
                    .param("expiresAt", utc(expiresAt))
                    .param("id", sessionId)
                    .update();
        }
        return issue(user, sessionId, expiresAt, tokenHash);
    }

    private LoginResponse issue(User user, UUID sessionId, Instant expiresAt, String parentHash) {
        String refreshToken = SecretValues.random();
        jdbc.sql("""
                INSERT INTO refresh_tokens (token_hash, session_id, parent_hash, expires_at)
                VALUES (:hash, :sessionId, :parent, :expiresAt)
                """)
                .param("hash", SecretValues.hash(refreshToken))
                .param("sessionId", sessionId)
                .param("parent", parentHash)
                .param("expiresAt", utc(expiresAt))
                .update();
        var access = tokens.issue(user.getId(), user.getRole(), sessionId, expiresAt);
        return new LoginResponse(access.accessToken(), access.expiresAt(), refreshToken, expiresAt,
                UserResponse.from(user));
    }

    private void ended(Set<UUID> sessionIds) {
        if (!sessionIds.isEmpty()) {
            events.publishEvent(new SessionsEnded(sessionIds));
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private record Session(long userId, Instant expiresAt) {}

    private record Token(String parentHash, Instant usedAt, Instant revokedAt, Instant expiresAt) {}
}
