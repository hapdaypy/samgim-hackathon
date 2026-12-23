package com.samgim.auth;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 비밀번호 재설정과 로그인 실패 제한. */
class AccountRecoveryIntegrationTest extends AccountTestSupport {
    @Test
    void tenFailuresBlockEvenTheRightPasswordButNotKakaoOrReset() throws Exception {
        String member = createMember();
        var kakao = FakeKakao.User.of(null, null, null);
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", Long.toString(kakao.id), member);
        String ip = newIp();
        for (int i = 0; i < 10; i++) {
            assertError(login(member, "wrong-password", "MEMBER", ip), 401, "INVALID_CREDENTIALS");
        }
        assertError(login(member, PASSWORD, "MEMBER", ip), 429, "TOO_MANY_REQUESTS");
        login(member, PASSWORD, "MEMBER", newIp()).andExpect(status().isOk());

        call("/auth/kakao", fields("code", KAKAO.code(kakao), "redirectUri", REDIRECT, "role", "MEMBER"), ip)
                .andExpect(jsonPath("$.result").value("LOGGED_IN"));
        call("/auth/password-reset", fields("verificationToken", verification(member, "PASSWORD_RESET"),
                "newPassword", NEW_PASSWORD), ip).andExpect(status().isOk());
    }

    @Test
    void countsPerEmailAcrossIpsAndPerIpAcrossUnknownEmails() throws Exception {
        String member = createMember();
        for (int i = 0; i < 30; i++) {
            assertError(login(member, "wrong-password", "MEMBER", newIp()), 401, "INVALID_CREDENTIALS");
        }
        assertError(login(member, PASSWORD, "MEMBER", newIp()), 429, "TOO_MANY_REQUESTS");

        String ip = newIp();
        for (int i = 0; i < 50; i++) {
            assertError(login(newEmail(), "wrong-password", "MEMBER", ip), 401, "INVALID_CREDENTIALS");
        }
        assertError(login(createMember(), PASSWORD, "MEMBER", ip), 429, "TOO_MANY_REQUESTS");
    }

    @Test
    void concurrentFailuresCannotExceedTheLimit() throws Exception {
        String member = createMember();
        String ip = newIp();
        var statuses = race(30, unchecked(() -> login(member, "wrong-password", "MEMBER", ip)));
        assertThat(statuses.stream().filter(value -> value == 401)).hasSize(10);
        assertThat(statuses.stream().filter(value -> value == 429)).hasSize(20);
    }

    @Test
    void forwardedForCannotEvadeTheIpLimit() throws Exception {
        String member = createMember();
        var client = HttpClient.newHttpClient();
        var statuses = new java.util.ArrayList<Integer>();
        for (int i = 0; i < 11; i++) {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PREFIX + "/auth/login"))
                    .header("Content-Type", "application/json")
                    .header("X-Forwarded-For", "203.0.113." + i)
                    .header("Forwarded", "for=203.0.113." + i)
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(
                            Map.of("email", member, "password", "wrong-password", "role", "MEMBER"))))
                    .build();
            statuses.add(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
        }
        assertThat(statuses.subList(0, 10)).containsOnly(401);
        assertThat(statuses.getLast()).isEqualTo(429);
    }

    @Test
    void resetEndsOtherSessionsAndLogsInThisDevice() throws Exception {
        String member = createMember();
        var device = connect(member);
        var old = openSession(member);
        JsonNode response = body(call("/auth/password-reset", fields("verificationToken",
                verification(member, "PASSWORD_RESET"), "newPassword", NEW_PASSWORD)).andExpect(status().isOk()));
        assertThat(response.at("/user/email").asString()).isEqualTo(member);
        assertThat(response.at("/user/role").asString()).isEqualTo("MEMBER");
        assertThat(sessionCount(member)).isOne();
        assertThat(device.awaitClose()).isEqualTo(4401);
        assertError(call("/auth/refresh", fields("refreshToken", old.refreshToken())), 401, "INVALID_REFRESH_TOKEN");
        call("/auth/refresh", fields("refreshToken", response.get("refreshToken").asString()))
                .andExpect(status().isOk());
        assertError(login(member, PASSWORD, "MEMBER", newIp()), 401, "INVALID_CREDENTIALS");
        login(member, NEW_PASSWORD, "MEMBER", newIp()).andExpect(status().isOk());
    }

    @Test
    void kakaoOnlyAccountGetsAPassword() throws Exception {
        String email = newEmail();
        kakaoSignup("MEMBER", ticket(KAKAO.code(email, "민수")), null, "민수").andExpect(status().isCreated());
        call("/auth/password-reset", fields("verificationToken", verification(email, "PASSWORD_RESET"),
                "newPassword", NEW_PASSWORD)).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.hasPassword").value(true));
        login(email, NEW_PASSWORD, "MEMBER", newIp()).andExpect(status().isOk());
    }

    @Test
    void resetRejectsBadTokensAndShortPasswords() throws Exception {
        String member = createMember();
        assertError(reset("wrong", NEW_PASSWORD), 400, "INVALID_VERIFICATION");
        assertError(reset(verification(member, "SIGNUP"), NEW_PASSWORD), 400, "INVALID_VERIFICATION");

        String expired = verification(member, "PASSWORD_RESET");
        jdbc.update("UPDATE email_verifications SET token_expires_at = now() WHERE email = ?", member);
        assertError(reset(expired, NEW_PASSWORD), 400, "INVALID_VERIFICATION");

        String token = verification(member, "PASSWORD_RESET");
        for (String password : List.of("1234567", "a".repeat(73), "가".repeat(25))) {
            assertError(reset(token, password), 400, "INVALID_INPUT");
        }
        reset(token, "12345678").andExpect(status().isOk());
        assertError(reset(token, NEW_PASSWORD), 400, "INVALID_VERIFICATION");
    }

    @Test
    void suspendedAccountKeepsItsPassword() throws Exception {
        String member = createMember();
        String token = verification(member, "PASSWORD_RESET");
        String before = passwordHash(member);
        suspend(member, null);
        assertError(reset(token, NEW_PASSWORD), 403, "ACCOUNT_SUSPENDED");
        assertThat(passwordHash(member)).isEqualTo(before);
        assertThat(sessionCount(member)).isZero();
    }

    @Test
    void adminTokenCannotReset() throws Exception {
        String admin = createAdmin();
        String token = "admin-reset" + admin;
        jdbc.update("""
                INSERT INTO email_verifications (email, purpose, code_hash, expires_at, created_at, token_hash,
                                                 token_expires_at)
                VALUES (?, 'PASSWORD_RESET', 'x', now(), now(), ?, now() + interval '5 minutes')
                """, admin, SecretValues.hash(token));
        String before = passwordHash(admin);
        assertError(reset(token, NEW_PASSWORD), 400, "INVALID_VERIFICATION");
        assertThat(passwordHash(admin)).isEqualTo(before);
        assertThat(sessionCount(admin)).isZero();
    }

    @Test
    void loginThatPassedTheCheckBeforeAResetMakesNoSession() throws Exception {
        String member = createMember();
        var login = new java.util.concurrent.CompletableFuture<Integer>();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            users.findByEmailForUpdate(member).orElseThrow();
            new Thread(() -> {
                try {
                    login.complete(login(member, PASSWORD, "MEMBER", newIp()).andReturn().getResponse().getStatus());
                } catch (Exception exception) {
                    login.completeExceptionally(exception);
                }
            }).start();
            // 로그인이 비밀번호 확인을 마치고 사용자 행 잠금을 기다릴 때까지.
            await().atMost(Duration.ofSeconds(10)).until(() -> count("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock' AND query ILIKE '%users%'
                    """) > 0);
            jdbc.update("UPDATE users SET password_hash = 'changed' WHERE email = ?", member);
        });
        assertThat(login.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(401);
        assertThat(sessionCount(member)).isZero();
    }

    @Test
    void overlappingResetAndOldPasswordLoginLeaveOnlyTheResetSession() throws Exception {
        for (int round = 0; round < 5; round++) {
            String member = createMember();
            String token = verification(member, "PASSWORD_RESET");
            var requests = new java.util.concurrent.ConcurrentLinkedQueue<Request>(List.of(
                    () -> reset(token, NEW_PASSWORD),
                    () -> login(member, PASSWORD, "MEMBER", newIp())));
            race(2, unchecked(() -> requests.poll().send()));
            assertThat(sessionCount(member)).isOne();
        }
    }

    private org.springframework.test.web.servlet.ResultActions reset(String token, String password)
            throws Exception {
        return call("/auth/password-reset", fields("verificationToken", token, "newPassword", password));
    }

    private String passwordHash(String email) {
        return jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
    }
}
