package com.samgim.auth;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import com.samgim.user.User;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * 토큰의 서명만 믿지 않는다. 세션이 그 사용자의 것으로 남아 있고, 역할이 DB와 같고, 정지 중이 아니어야 한다.
 * JwtDecoder에 붙으므로 HTTP 요청과 WebSocket이 같은 검사를 거친다.
 */
@Component
class SessionTokenValidator implements OAuth2TokenValidator<Jwt> {
    private final JdbcClient jdbc;

    SessionTokenValidator(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        return isActive(jwt)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    private boolean isActive(Jwt jwt) {
        if (jwt.getExpiresAt() == null
                || !(jwt.getClaims().get("sub") instanceof String subject)
                || !(jwt.getClaims().get("role") instanceof String role)
                || !(jwt.getClaims().get("sid") instanceof String sid)) {
            return false;
        }
        long userId;
        UUID sessionId;
        try {
            userId = Long.parseLong(subject);
            sessionId = UUID.fromString(sid);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM auth_sessions s JOIN users u ON u.id = s.user_id
                    WHERE s.id = :sessionId AND s.user_id = :userId AND s.expires_at > :now AND u.role = :role
                      AND NOT %s)
                """.formatted(User.suspendedSql("u")))
                .param("sessionId", sessionId)
                .param("userId", userId)
                .param("role", role)
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .query(Boolean.class)
                .single();
    }
}
