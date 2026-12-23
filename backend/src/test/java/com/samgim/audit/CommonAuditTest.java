package com.samgim.audit;

import java.time.Instant;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import com.samgim.common.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** docs/api/00-common.md */
class CommonAuditTest extends AuditSupport {
    @Test
    void tokenSignedWithAnotherKeyIsUnauthorized() throws Exception {
        var key = new SecretKeySpec(UUID.randomUUID().toString().getBytes(), "HmacSHA256");
        var encoder = NimbusJwtEncoder.withSecretKey(key).algorithm(MacAlgorithm.HS256).build();
        var claims = JwtClaimsSet.builder()
                .subject(Long.toString(userId(MEMBER)))
                .claim("role", Role.MEMBER.name())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();

        assertError(perform(get(PREFIX + "/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)),
                401, "UNAUTHORIZED");
    }

    @Test
    void unsignedTokenIsUnauthorized() throws Exception {
        // {"alg":"none"}.{"sub":"1","role":"MEMBER","exp":9999999999}.
        String token = "eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIiwicm9sZSI6Ik1FTUJFUiIsImV4cCI6OTk5OTk5OTk5OX0.";

        assertError(perform(get(PREFIX + "/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)),
                401, "UNAUTHORIZED");
    }

    @Test
    void publicRoutesIgnoreAStaleToken() throws Exception {
        assertError(perform(get(PREFIX + "/media/photos/0123456789abcdef0123456789abcdef.png")
                .header(HttpHeaders.AUTHORIZATION, "Bearer stale")), 404, "NOT_FOUND");
    }

    @Test
    void loginIgnoresAStaleToken() throws Exception {
        var body = "{\"email\":\"" + MEMBER + "\",\"password\":\"password\",\"role\":\"MEMBER\"}";

        perform(json(post(PREFIX + "/auth/login"), body).header(HttpHeaders.AUTHORIZATION, "Bearer stale")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=abc", "size=-1", "cursor=", "size=99999999999"})
    void malformedPagingIsBadRequest(String query) throws Exception {
        var parts = query.split("=", -1);

        assertError(api(MEMBER, get(PREFIX + "/trainers").param(parts[0], parts[1])), 400, "INVALID_INPUT");
    }

    @Test
    void unacceptableAcceptHeaderIsNotAServerError() throws Exception {
        var response = api(MEMBER, get(PREFIX + "/users/me").accept("application/xml"));

        assertThat(statusOf(response)).isLessThan(500);
    }
}
