package com.samgim.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import com.samgim.common.ApiException;
import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.transaction.IllegalTransactionStateException;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SessionIntegrationTest extends ApiTestSupport {
    private static final String LOGIN = PREFIX + "/auth/login";
    private static final String REFRESH = PREFIX + "/auth/refresh";
    private static final String LOGOUT = PREFIX + "/auth/logout";
    private static final String ME = PREFIX + "/users/me";

    @Autowired JwtEncoder encoder;
    @Autowired JwtDecoder decoder;
    @Autowired SignupBans bans;

    @Test
    void accessTokenCarriesSubjectRoleAndSessionWithRoleLifetime() {
        String member = createMember();
        Jwt token = decoder.decode(openSession(member).accessToken());
        assertThat(token.getSubject()).isEqualTo(Long.toString(userId(member)));
        assertThat(token.getClaimAsString("role")).isEqualTo("MEMBER");
        assertThat(token.getClaimAsString("sid")).isEqualTo(sessionIds(member).getFirst().toString());
        assertThat(Duration.between(token.getIssuedAt(), token.getExpiresAt())).isEqualTo(Duration.ofHours(1));

        Jwt admin = decoder.decode(openSession(createAdmin()).accessToken());
        assertThat(Duration.between(admin.getIssuedAt(), admin.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void loginResponseHasRefreshTokenAndAccountFields() throws Exception {
        String member = createMember();
        JsonNode response = body(login(member, PASSWORD, "MEMBER").andExpect(status().isOk()));
        assertThat(response.propertyNames()).containsExactlyInAnyOrder(
                "accessToken", "expiresAt", "refreshToken", "refreshExpiresAt", "user");
        assertThat(response.get("user").propertyNames()).containsExactlyInAnyOrder(
                "id", "email", "name", "role", "hasPassword", "kakaoLinked", "lastWarning");
        assertThat(response.at("/user/hasPassword").asBoolean()).isTrue();
        assertThat(response.at("/user/kakaoLinked").asBoolean()).isFalse();
        assertThat(response.at("/user/lastWarning").isNull()).isTrue();
        assertThat(Instant.parse(response.get("refreshExpiresAt").asString()))
                .isBetween(Instant.now().plus(Duration.ofDays(89)), Instant.now().plus(Duration.ofDays(90)));

        jdbc.update("""
                UPDATE users SET kakao_id = ?, password_hash = NULL, warning_reason = '경고 사유',
                                 warned_at = '2026-12-23T06:10:00Z'
                WHERE email = ?
                """, "kakao-" + userId(member), member);
        perform(bearer(get(ME), response.get("accessToken").asString()))
                .andExpect(jsonPath("$.hasPassword").value(false))
                .andExpect(jsonPath("$.kakaoLinked").value(true))
                .andExpect(jsonPath("$.lastWarning.reason").value("경고 사유"))
                .andExpect(jsonPath("$.lastWarning.warnedAt").value("2026-12-23T06:10:00Z"));
    }

    @Test
    void refreshTokenIsRandomAndOnlyItsHashIsStored() throws Exception {
        String member = createMember();
        String first = openSession(member).refreshToken();
        String second = openSession(member).refreshToken();
        assertThat(first).hasSize(43).isNotEqualTo(second);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", Long.class,
                sha256(first))).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", Long.class,
                first)).isZero();
    }

    @Test
    void tokensWithoutAMatchingSessionAreUnauthorized() throws Exception {
        String member = createMember();
        String other = createMember();
        openSession(member);
        openSession(other);
        long id = userId(member);

        for (String sessionId : new String[] {null, "not-a-uuid", UUID.randomUUID().toString(),
                sessionIds(other).getFirst().toString()}) {
            assertError(perform(bearer(get(ME), token(id, "MEMBER", sessionId))), 401, "UNAUTHORIZED");
        }
        perform(bearer(get(ME), token(id, "MEMBER", sessionIds(member).getFirst().toString())))
                .andExpect(status().isOk());
    }

    @Test
    void expiredSessionRejectsItsAccessToken() throws Exception {
        String member = createMember();
        String token = accessToken(member);
        jdbc.update("UPDATE auth_sessions SET expires_at = now() - interval '1 second' WHERE user_id = ?",
                userId(member));
        assertError(perform(bearer(get(ME), token)), 401, "UNAUTHORIZED");
    }

    @Test
    void roleChangeAndSuspensionRejectIssuedTokens() throws Exception {
        String member = createMember();
        String token = accessToken(member);
        jdbc.update("UPDATE users SET role = 'TRAINER' WHERE email = ?", member);
        assertError(perform(bearer(get(ME), token)), 401, "UNAUTHORIZED");
        jdbc.update("UPDATE users SET role = 'MEMBER' WHERE email = ?", member);

        suspend(member, Instant.now().plus(Duration.ofDays(7)));
        assertError(perform(bearer(get(ME), token)), 401, "UNAUTHORIZED");
        suspend(member, null);
        assertError(perform(bearer(get(ME), token)), 401, "UNAUTHORIZED");
        // 기한이 지나면 저장된 상태가 아직 SUSPENDED여도 통과한다.
        suspend(member, Instant.now().minusSeconds(1));
        perform(bearer(get(ME), token)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"garbage", "expired"})
    void publicAuthEndpointsIgnoreABadBearerToken(String kind) throws Exception {
        String member = createMember();
        String bad = kind.equals("garbage") ? "garbage" : expiredToken(member);
        var login = body(perform(bearer(loginRequest(member, PASSWORD, "MEMBER"), bad)).andExpect(status().isOk()));
        var refreshed = body(perform(bearer(refreshRequest(REFRESH, login.get("refreshToken").asString()), bad))
                .andExpect(status().isOk()));
        perform(bearer(refreshRequest(LOGOUT, refreshed.get("refreshToken").asString()), bad))
                .andExpect(status().isNoContent());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"member", "ADMIN", "COACH", ""})
    void loginRequiresAKnownRole(String role) throws Exception {
        assertError(login(createMember(), PASSWORD, role), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("role"));
    }

    @Test
    void loginNormalizesEmail() throws Exception {
        String member = createMember();
        login("  " + member.toUpperCase() + " ", PASSWORD, "MEMBER").andExpect(status().isOk());
    }

    @Test
    void loginDoesNotTellWhyCredentialsFailed() throws Exception {
        String member = createMember();
        String kakaoOnly = createMember();
        jdbc.update("UPDATE users SET kakao_id = ?, password_hash = NULL WHERE email = ?",
                "kakao-" + userId(kakaoOnly), kakaoOnly);

        var responses = new ArrayList<JsonNode>();
        for (var request : List.of(List.of("nobody@example.com", PASSWORD), List.of(member, "wrong-password"),
                List.of(kakaoOnly, PASSWORD), List.of(createAdmin(), PASSWORD))) {
            responses.add(body(assertError(login(request.get(0), request.get(1), "MEMBER"),
                    401, "INVALID_CREDENTIALS")));
        }
        assertThat(responses).containsOnly(responses.getFirst());
    }

    @Test
    void roleMismatchIsReportedOnlyAfterTheRightPassword() throws Exception {
        String member = createMember();
        assertError(login(member, PASSWORD, "TRAINER"), 409, "ROLE_MISMATCH");
        assertError(login(member, "wrong-password", "TRAINER"), 401, "INVALID_CREDENTIALS");
        suspend(member, null);
        assertError(login(member, PASSWORD, "TRAINER"), 409, "ROLE_MISMATCH");
    }

    @Test
    void suspendedAccountsGetNoSession() throws Exception {
        String member = createMember();
        suspend(member, null);
        assertError(login(member, PASSWORD, "MEMBER"), 403, "ACCOUNT_SUSPENDED");
        assertError(login(member, "wrong-password", "MEMBER"), 401, "INVALID_CREDENTIALS");
        assertThatThrownBy(() -> openSession(member)).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.getCode()).isEqualTo("ACCOUNT_SUSPENDED"));
        assertThat(sessionIds(member)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2099-01-05T14:59:59Z=1월 5일", "2099-01-05T15:00:00Z=1월 6일", "=관리자가 풀 때"})
    void suspensionMessageShowsTheKoreanDateAndReason(String example) throws Exception {
        String[] parts = example.split("=");
        String member = createMember();
        suspend(member, parts[0].isEmpty() ? null : Instant.parse(parts[0]));
        assertError(login(member, PASSWORD, "MEMBER"), 403, "ACCOUNT_SUSPENDED")
                .andExpect(jsonPath("$.message").value(parts[1] + "까지 이용이 제한된 계정이에요. 사유: 욕설을 확인했습니다."));
    }

    @Test
    void expiredSuspensionAllowsLogin() throws Exception {
        String member = createMember();
        suspend(member, Instant.now().minusSeconds(1));
        login(member, PASSWORD, "MEMBER").andExpect(status().isOk());
    }

    @Test
    void refreshRotatesBothTokensAndExtendsTheSession() throws Exception {
        String member = createMember();
        var login = openSession(member);
        jdbc.update("UPDATE auth_sessions SET expires_at = now() + interval '1 day' WHERE user_id = ?",
                userId(member));

        var refreshed = body(refresh(login.refreshToken()).andExpect(status().isOk()));
        assertThat(refreshed.get("refreshToken").asString()).isNotEqualTo(login.refreshToken());
        assertThat(refreshed.get("accessToken").asString()).isNotBlank();
        assertThat(refreshed.at("/user/email").asString()).isEqualTo(member);
        Instant expiresAt = Instant.parse(refreshed.get("refreshExpiresAt").asString());
        assertThat(expiresAt).isAfter(Instant.now().plus(Duration.ofDays(89)));
        assertThat(jdbc.queryForObject("SELECT expires_at FROM auth_sessions WHERE user_id = ?",
                OffsetDateTime.class, userId(member)).toInstant()).isEqualTo(expiresAt);
        perform(bearer(get(ME), refreshed.get("accessToken").asString())).andExpect(status().isOk());
    }

    @Test
    void reuseWithinTheGracePeriodIssuesASibling() throws Exception {
        String token = openSession(createMember()).refreshToken();
        String first = refreshed(token);
        String second = refreshed(token);
        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void concurrentRefreshOfOneTokenSucceedsTwice() throws Exception {
        String token = openSession(createMember()).refreshToken();
        assertThat(race(token, token)).containsExactly(200, 200);
    }

    @Test
    void reuseAfterTheGracePeriodEndsTheSession() throws Exception {
        String member = createMember();
        var login = openSession(member);
        String child = refreshed(login.refreshToken());
        usedSecondsAgo(login.refreshToken(), 61);

        assertError(refresh(login.refreshToken()), 401, "INVALID_REFRESH_TOKEN");
        assertThat(sessionIds(member)).isEmpty();
        assertError(refresh(child), 401, "INVALID_REFRESH_TOKEN");
        assertError(perform(bearer(get(ME), login.accessToken())), 401, "UNAUTHORIZED");
    }

    @Test
    void gracePeriodIsCountedFromTheFirstUse() throws Exception {
        String member = createMember();
        String token = openSession(member).refreshToken();
        refreshed(token);
        usedSecondsAgo(token, 50);
        var firstUse = usedAt(token);

        refreshed(token);
        assertThat(usedAt(token)).isEqualTo(firstUse);
        usedSecondsAgo(token, 60);
        assertError(refresh(token), 401, "INVALID_REFRESH_TOKEN");
        assertThat(sessionIds(member)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void usingOneSiblingRevokesTheOthersAndTheParent(boolean reuseParent) throws Exception {
        String member = createMember();
        String parent = openSession(member).refreshToken();
        // 부모가 있는 토큰에서 형제를 만든다.
        String token = refreshed(parent);
        String first = refreshed(token);
        String second = refreshed(token);
        refreshed(first);

        assertError(refresh(reuseParent ? token : second), 401, "INVALID_REFRESH_TOKEN");
        assertThat(sessionIds(member)).isEmpty();
    }

    @Test
    void concurrentSiblingsDoNotBothContinue() throws Exception {
        String member = createMember();
        String token = openSession(member).refreshToken();
        String first = refreshed(token);
        String second = refreshed(token);

        assertThat(race(first, second)).containsExactlyInAnyOrder(200, 401);
        assertThat(sessionIds(member)).isEmpty();
    }

    @Test
    void unknownExpiredAndEmptyRefreshTokens() throws Exception {
        assertError(refresh("unknown"), 401, "INVALID_REFRESH_TOKEN");
        String expired = openSession(createMember()).refreshToken();
        jdbc.update("UPDATE refresh_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                sha256(expired));
        assertError(refresh(expired), 401, "INVALID_REFRESH_TOKEN");
        assertError(refresh(" "), 400, "INVALID_INPUT");
        assertError(perform(json(post(REFRESH), "{}")), 400, "INVALID_INPUT");
    }

    @Test
    void adminSessionIsNotExtendedAndOutlivesNoAccessToken() throws Exception {
        String admin = createAdmin();
        var login = openSession(admin);
        assertThat(login.refreshExpiresAt())
                .isBetween(Instant.now().plus(Duration.ofMinutes(479)), Instant.now().plus(Duration.ofHours(8)));

        var refreshed = body(refresh(login.refreshToken()).andExpect(status().isOk()));
        assertThat(Instant.parse(refreshed.get("refreshExpiresAt").asString())).isEqualTo(login.refreshExpiresAt());

        jdbc.update("UPDATE auth_sessions SET expires_at = now() + interval '5 minutes' WHERE user_id = ?",
                userId(admin));
        var last = body(refresh(refreshed.get("refreshToken").asString()).andExpect(status().isOk()));
        assertThat(Instant.parse(last.get("expiresAt").asString()))
                .isBeforeOrEqualTo(Instant.parse(last.get("refreshExpiresAt").asString()))
                .isBefore(Instant.now().plus(Duration.ofMinutes(6)));
    }

    @Test
    void logoutEndsOnlyThatSessionWithoutAnAccessToken() throws Exception {
        String member = createMember();
        var device = openSession(member);
        var other = openSession(member);

        perform(refreshRequest(LOGOUT, device.refreshToken())).andExpect(status().isNoContent());
        assertError(perform(bearer(get(ME), device.accessToken())), 401, "UNAUTHORIZED");
        assertError(refresh(device.refreshToken()), 401, "INVALID_REFRESH_TOKEN");
        perform(bearer(get(ME), other.accessToken())).andExpect(status().isOk());
        perform(refreshRequest(LOGOUT, device.refreshToken())).andExpect(status().isNoContent());
        perform(refreshRequest(LOGOUT, "unknown")).andExpect(status().isNoContent());
    }

    @Test
    void logoutWithAUsedTokenEndsTheSession() throws Exception {
        String member = createMember();
        String token = openSession(member).refreshToken();
        refreshed(token);
        perform(refreshRequest(LOGOUT, token)).andExpect(status().isNoContent());
        assertThat(sessionIds(member)).isEmpty();
    }

    @Test
    void sessionsCanOnlyBeOpenedInsideATransaction() {
        var user = users.findById(userId(createMember())).orElseThrow();
        assertThatThrownBy(() -> sessions.open(user)).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void signupBansStoreOnlyHashesAndKeepTheLaterExpiry() {
        String email = "banned-" + UUID.randomUUID() + "@example.com";
        String kakaoId = "kakao-" + UUID.randomUUID().toString().substring(0, 20);
        assertThat(bans.isBanned(email, kakaoId)).isFalse();
        assertThat(bans.emailHash(" " + email.toUpperCase())).isEqualTo(bans.emailHash(email))
                .hasSize(64).isNotEqualTo(bans.kakaoHash(email));

        Instant later = Instant.parse("2099-03-01T00:00:00Z");
        bans.add(SignupBans.Kind.EMAIL, bans.emailHash(email), later);
        bans.add(SignupBans.Kind.EMAIL, bans.emailHash(email), Instant.parse("2099-01-01T00:00:00Z"));
        assertThat(jdbc.queryForObject("SELECT expires_at FROM signup_bans WHERE value_hash = ?",
                OffsetDateTime.class, bans.emailHash(email)).toInstant()).isEqualTo(later);
        assertThat(bans.isBanned(email, null)).isTrue();
        assertThat(bans.isBanned(null, kakaoId)).isFalse();
        assertThatThrownBy(() -> bans.requireNotBanned(email, null)).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.getCode()).isEqualTo("ACCOUNT_SUSPENDED"));

        bans.add(SignupBans.Kind.KAKAO, bans.kakaoHash(kakaoId), Instant.now().minusSeconds(1));
        assertThat(bans.isBanned(null, kakaoId)).isFalse();
    }

    private org.springframework.test.web.servlet.ResultActions login(String email, String password, String role)
            throws Exception {
        return perform(loginRequest(email, password, role));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder loginRequest(
            String email, String password, String role) {
        var request = mapper.createObjectNode().put("email", email).put("password", password);
        if (role != null) {
            request.put("role", role);
        }
        return json(post(LOGIN), request.toString());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder refreshRequest(
            String path, String refreshToken) {
        return json(post(path), mapper.writeValueAsString(Map.of("refreshToken", refreshToken)));
    }

    private org.springframework.test.web.servlet.ResultActions refresh(String token) throws Exception {
        return perform(refreshRequest(REFRESH, token));
    }

    private String refreshed(String token) throws Exception {
        return body(refresh(token).andExpect(status().isOk())).get("refreshToken").asString();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder bearer(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private List<Integer> race(String one, String two) throws Exception {
        var start = new CyclicBarrier(2);
        var results = new ArrayList<CompletableFuture<Integer>>();
        for (String token : List.of(one, two)) {
            results.add(CompletableFuture.supplyAsync(() -> {
                try {
                    start.await(10, TimeUnit.SECONDS);
                    return refresh(token).andReturn().getResponse().getStatus();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            }));
        }
        return List.of(results.get(0).get(10, TimeUnit.SECONDS), results.get(1).get(10, TimeUnit.SECONDS));
    }

    private void usedSecondsAgo(String token, int seconds) {
        jdbc.update("UPDATE refresh_tokens SET used_at = now() - ? * interval '1 second' WHERE token_hash = ?",
                seconds, sha256(token));
    }

    private OffsetDateTime usedAt(String token) {
        return jdbc.queryForObject("SELECT used_at FROM refresh_tokens WHERE token_hash = ?", OffsetDateTime.class,
                sha256(token));
    }

    private List<UUID> sessionIds(String email) {
        return jdbc.queryForList("SELECT id FROM auth_sessions WHERE user_id = ?", UUID.class, userId(email));
    }

    private String token(long userId, String role, String sessionId) {
        var claims = JwtClaimsSet.builder()
                .subject(Long.toString(userId))
                .claim("role", role)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60));
        if (sessionId != null) {
            claims.claim("sid", sessionId);
        }
        return encode(claims.build());
    }

    private String expiredToken(String email) {
        return encode(JwtClaimsSet.builder()
                .subject(Long.toString(userId(email)))
                .claim("role", "MEMBER")
                .issuedAt(Instant.now().minusSeconds(7200))
                .expiresAt(Instant.now().minusSeconds(3600))
                .build());
    }

    private String encode(JwtClaimsSet claims) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
