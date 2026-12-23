package com.samgim.common;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
public class JwtTokenProvider {
    private static final Duration LIFETIME = Duration.ofHours(1);
    private static final Duration ADMIN_LIFETIME = Duration.ofMinutes(15);

    private final JwtEncoder encoder;

    public JwtTokenProvider(JwtEncoder encoder) {
        this.encoder = encoder;
    }

    /** 접근 토큰은 세션보다 오래가지 않는다. */
    public IssuedToken issue(long userId, Role role, UUID sessionId, Instant sessionExpiresAt) {
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(role == Role.ADMIN ? ADMIN_LIFETIME : LIFETIME);
        Instant sessionEnd = sessionExpiresAt.truncatedTo(ChronoUnit.SECONDS);
        if (sessionEnd.isBefore(expiresAt)) {
            expiresAt = sessionEnd;
        }
        var claims = JwtClaimsSet.builder()
                .subject(Long.toString(userId))
                .claim("role", role.name())
                .claim("sid", sessionId.toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        String accessToken = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(accessToken, expiresAt);
    }

    public record IssuedToken(String accessToken, Instant expiresAt) {}
}
