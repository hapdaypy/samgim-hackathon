package com.samgim.auth;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class KakaoIntegrationTest extends AccountTestSupport {
    @Autowired SignupBans bans;
    @Autowired DataSource dataSource;

    @Test
    void rejectsUnlistedRedirectUriWithoutCallingKakao() throws Exception {
        String code = KAKAO.code(newEmail(), "민수");
        assertError(call("/auth/kakao", fields("code", code, "redirectUri", "https://evil.example.com", "role",
                "MEMBER")), 400, "INVALID_INPUT");
        assertThat(KAKAO.tokenRequests).noneMatch(form -> code.equals(form.get("code")));
    }

    @Test
    void sendsKeysToKakaoAndLogsInLinkedAccount() throws Exception {
        String member = createMember();
        var user = new FakeKakao.User(Math.abs(member.hashCode()), null, null, null, null);
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", Long.toString(user.id), member);
        String code = KAKAO.code(user);
        JsonNode response = kakaoTicket(code, "MEMBER");
        assertThat(response.get("result").asString()).isEqualTo("LOGGED_IN");
        assertThat(response.at("/session/user/email").asString()).isEqualTo(member);
        assertThat(response.at("/session/user/kakaoLinked").asBoolean()).isTrue();
        assertThat(response.get("kakaoTicket").isNull()).isTrue();
        assertThat(response.get("email").isNull()).isTrue();
        assertThat(response.get("name").isNull()).isTrue();
        assertThat(KAKAO.tokenRequests).anySatisfy(form -> assertThat(form)
                .containsEntry("code", code)
                .containsEntry("grant_type", "authorization_code")
                .containsEntry("client_id", "test-rest-key")
                .containsEntry("client_secret", "test-client-secret")
                .containsEntry("redirect_uri", REDIRECT));
    }

    @Test
    void asksToLinkWhenTheVerifiedEmailHasAnAccount() throws Exception {
        String member = createMember();
        JsonNode response = kakaoTicket(KAKAO.code(member.toUpperCase(), "민수"), "MEMBER");
        assertThat(response.get("result").asString()).isEqualTo("LINK_REQUIRED");
        assertThat(response.get("email").asString()).isEqualTo(member);
        assertThat(response.get("session").isNull()).isTrue();
        assertThat(response.get("kakaoTicket").asString()).isNotBlank();
        assertThat(sessionCount(member)).isZero();
    }

    @Test
    void asksToSignUpWithOrWithoutEmailAndNickname() throws Exception {
        String email = newEmail();
        JsonNode full = kakaoTicket(KAKAO.code(email, "민수"), "MEMBER");
        assertThat(full.get("result").asString()).isEqualTo("SIGNUP_REQUIRED");
        assertThat(full.get("email").asString()).isEqualTo(email);
        assertThat(full.get("name").asString()).isEqualTo("민수");
        assertThat(count("SELECT count(*) FROM kakao_tickets WHERE token_hash = ?",
                full.get("kakaoTicket").asString())).isZero();

        JsonNode empty = kakaoTicket(KAKAO.code((String) null, null), "MEMBER");
        assertThat(empty.get("result").asString()).isEqualTo("SIGNUP_REQUIRED");
        assertThat(empty.get("email").isNull()).isTrue();
        assertThat(empty.get("name").isNull()).isTrue();

        JsonNode longName = kakaoTicket(KAKAO.code((String) null, "가".repeat(80)), "MEMBER");
        assertThat(longName.get("name").asString()).isEqualTo("가".repeat(50));
    }

    @Test
    void unverifiedEmailIsTreatedAsMissing() throws Exception {
        String member = createMember();
        for (Boolean[] flags : new Boolean[][] {{false, true}, {true, false}, {null, true}, {true, null}}) {
            JsonNode response = kakaoTicket(KAKAO.code(FakeKakao.User.of(member, flags[0], flags[1])), "MEMBER");
            assertThat(response.get("result").asString()).isEqualTo("SIGNUP_REQUIRED");
            assertThat(response.get("email").isNull()).isTrue();
        }
    }

    @Test
    void mapsKakaoFailures() throws Exception {
        assertError(kakaoLogin("unknown-code", "MEMBER"), 400, "KAKAO_LOGIN_FAILED");

        var broken = FakeKakao.User.of(newEmail(), true, true);
        broken.tokenStatus = 500;
        assertError(kakaoLogin(KAKAO.code(broken), "MEMBER"), 503, "KAKAO_UNAVAILABLE");

        // 두 호출은 각각 5초 안이지만 합치면 넘는다.
        var slow = FakeKakao.User.of(newEmail(), true, true);
        slow.tokenDelayMillis = 3000;
        slow.userDelayMillis = 3000;
        String code = KAKAO.code(slow);
        Instant started = Instant.now();
        assertError(kakaoLogin(code, "MEMBER"), 503, "KAKAO_UNAVAILABLE");
        assertThat(Duration.between(started, Instant.now()))
                .isBetween(Duration.ofSeconds(5), Duration.ofMillis(5900));
    }

    @Test
    void holdsNoDatabaseConnectionWhileWaitingForKakao() throws Exception {
        var pool = ((HikariDataSource) dataSource).getHikariPoolMXBean();
        var failure = new AtomicReference<Throwable>();
        var user = FakeKakao.User.of(newEmail(), true, true);
        user.onToken = () -> {
            try {
                // 예약 작업이 잠깐 쓰는 연결은 곧 돌아온다. 요청이 잡고 있으면 0이 되지 않는다.
                await().atMost(Duration.ofSeconds(2)).until(() -> pool.getActiveConnections() == 0);
            } catch (Throwable exception) {
                failure.set(exception);
            }
        };
        kakaoLogin(KAKAO.code(user), "MEMBER").andExpect(status().isOk());
        assertThat(failure.get()).isNull();
    }

    @Test
    void roleMismatchForLinkedOrLinkableAccount() throws Exception {
        String trainer = createTrainer();
        assertError(kakaoLogin(KAKAO.code(trainer, "민수"), "MEMBER"), 409, "ROLE_MISMATCH");

        var user = FakeKakao.User.of(null, null, null);
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", Long.toString(user.id), trainer);
        assertError(kakaoLogin(KAKAO.code(user), "MEMBER"), 409, "ROLE_MISMATCH");
        kakaoLogin(KAKAO.code(user), "TRAINER").andExpect(status().isOk());
    }

    @Test
    void suspendedLinkedAccountGetsNoSession() throws Exception {
        String member = createMember();
        var user = FakeKakao.User.of(null, null, null);
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", Long.toString(user.id), member);
        suspend(member, null);
        assertError(kakaoLogin(KAKAO.code(user), "MEMBER"), 403, "ACCOUNT_SUSPENDED");
        assertThat(sessionCount(member)).isZero();
    }

    @Test
    void bannedKakaoOrEmailIsRefusedWithoutALinkedAccount() throws Exception {
        Instant later = Instant.now().plus(1, ChronoUnit.DAYS);
        var user = FakeKakao.User.of(null, null, null);
        bans.add(SignupBans.Kind.KAKAO, bans.kakaoHash(Long.toString(user.id)), later);
        assertError(kakaoLogin(KAKAO.code(user), "MEMBER"), 403, "ACCOUNT_SUSPENDED");

        String email = newEmail();
        bans.add(SignupBans.Kind.EMAIL, bans.emailHash(email), later);
        assertError(kakaoLogin(KAKAO.code(email, "민수"), "MEMBER"), 403, "ACCOUNT_SUSPENDED");
    }

    @Test
    void adminEmailIsNeverLinkedOrLoggedIn() throws Exception {
        String admin = createAdmin();
        JsonNode response = kakaoTicket(KAKAO.code(admin, "민수"), "MEMBER");
        assertThat(response.get("result").asString()).isEqualTo("LINK_REQUIRED");
        String ticket = response.get("kakaoTicket").asString();
        assertError(link("MEMBER", ticket, PASSWORD, null), 401, "INVALID_CREDENTIALS");
        jdbc.update("""
                INSERT INTO email_verifications (email, purpose, code_hash, expires_at, created_at, token_hash,
                                                 token_expires_at)
                VALUES (?, 'SIGNUP', 'x', now(), now(), ?, now() + interval '5 minutes')
                """, admin, SecretValues.hash("admin-token" + admin));
        assertError(link("MEMBER", ticket, null, "admin-token" + admin), 401, "INVALID_CREDENTIALS");
        assertThat(jdbc.queryForObject("SELECT kakao_id FROM users WHERE email = ?", String.class, admin)).isNull();
        assertThat(sessionCount(admin)).isZero();
    }

    @Test
    void signsUpWithKakaoEmail() throws Exception {
        String email = newEmail();
        String ticket = ticket(KAKAO.code(email, "민수"));
        assertError(kakaoSignup("MEMBER", ticket, "something", "민수"), 400, "INVALID_INPUT");
        kakaoSignup("MEMBER", ticket, null, "민수").andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.hasPassword").value(false))
                .andExpect(jsonPath("$.user.kakaoLinked").value(true));
        assertThat(count("SELECT count(*) FROM user_agreements WHERE user_id = ?", userId(email))).isOne();
        assertError(kakaoSignup("MEMBER", ticket, null, "민수"), 400, "INVALID_KAKAO_TICKET");
    }

    @Test
    void signsUpWithoutKakaoEmailByVerifying() throws Exception {
        String ticket = ticket(KAKAO.code((String) null, "민수"));
        assertError(kakaoSignup("TRAINER", ticket, null, "박코치"), 400, "INVALID_INPUT");
        String email = newEmail();
        kakaoSignup("TRAINER", ticket, verification(email, "SIGNUP"), "박코치").andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.role").value("TRAINER"));
        assertThat(count("SELECT count(*) FROM trainer_profiles WHERE user_id = ? AND approval_status = 'PENDING'",
                userId(email))).isOne();
        assertThat(count("SELECT count(*) FROM email_verifications WHERE email = ? AND token_hash IS NOT NULL", email))
                .isZero();
    }

    @Test
    void rejectsWrongExpiredTickets() throws Exception {
        assertError(kakaoSignup("MEMBER", "wrong", null, "이름"), 400, "INVALID_KAKAO_TICKET");
        String member = createMember();
        String ticket = ticket(KAKAO.code(member, "민수"));
        jdbc.update("UPDATE kakao_tickets SET expires_at = now() WHERE email = ?", member);
        assertError(link("MEMBER", ticket, PASSWORD, null), 400, "INVALID_KAKAO_TICKET");
    }

    @Test
    void usedEmailKeepsTheTicketForLinking() throws Exception {
        String member = createMember();
        String ticket = ticket(KAKAO.code(member, "민수"));
        assertError(kakaoSignup("MEMBER", ticket, null, "민수"), 409, "EMAIL_ALREADY_USED");
        link("MEMBER", ticket, PASSWORD, null).andExpect(status().isOk());
    }

    @Test
    void concurrentKakaoSignupsCreateOneAccount() throws Exception {
        for (int round = 0; round < 3; round++) {
            var user = FakeKakao.User.of(newEmail(), true, true);
            var tickets = new java.util.concurrent.ConcurrentLinkedQueue<>(
                    List.of(ticket(KAKAO.code(user)), ticket(KAKAO.code(user))));
            var errors = new java.util.concurrent.ConcurrentLinkedQueue<String>();
            assertThat(race(2, unchecked(() -> {
                var response = kakaoSignup("MEMBER", tickets.poll(), null, "민수");
                if (response.andReturn().getResponse().getStatus() != 201) {
                    errors.add(body(response).get("code").asString());
                }
                return response;
            }))).containsExactly(201, 409);
            assertThat(errors).containsExactly("KAKAO_ALREADY_LINKED");
            assertThat(count("SELECT count(*) FROM users WHERE kakao_id = ?", Long.toString(user.id))).isOne();

            String ticket = ticket(KAKAO.code(newEmail(), "민수"));
            assertThat(race(2, unchecked(() -> kakaoSignup("MEMBER", ticket, null, "민수"))))
                    .containsExactly(201, 400);
        }
    }

    @Test
    void pendingUnlinkBlocksSignupAndLinkUntilDone() throws Exception {
        for (boolean linking : new boolean[] {false, true}) {
            String email = linking ? createMember() : newEmail();
            var user = FakeKakao.User.of(email, true, true);
            String kakaoId = Long.toString(user.id);
            String ticket = ticket(KAKAO.code(user));
            jdbc.update("""
                    INSERT INTO cleanup_jobs (kind, target, attempts, next_attempt_at, created_at)
                    VALUES ('KAKAO_UNLINK', ?, 1, now() + interval '1 hour', now())
                    """, kakaoId);
            var request = unchecked(() -> linking ? link("MEMBER", ticket, PASSWORD, null)
                    : kakaoSignup("MEMBER", ticket, null, "민수"));
            assertError(request.get(), 503, "KAKAO_UNAVAILABLE");
            assertThat(count("SELECT count(*) FROM cleanup_jobs WHERE target = ? AND next_attempt_at <= now()",
                    kakaoId)).isOne();
            assertThat(count("SELECT count(*) FROM users WHERE kakao_id = ?", kakaoId)).isZero();

            jdbc.update("UPDATE cleanup_jobs SET attempts = 0 WHERE target = ?", kakaoId);
            request.get().andExpect(status().is(linking ? 200 : 201));
            assertThat(count("SELECT count(*) FROM cleanup_jobs WHERE target = ?", kakaoId)).isZero();
        }
    }

    @Test
    void bannedKakaoOrEmailCannotSignUp() throws Exception {
        Instant later = Instant.now().plus(1, ChronoUnit.DAYS);
        var user = FakeKakao.User.of(newEmail(), true, true);
        String ticket = ticket(KAKAO.code(user));
        bans.add(SignupBans.Kind.KAKAO, bans.kakaoHash(Long.toString(user.id)), later);
        assertError(kakaoSignup("MEMBER", ticket, null, "민수"), 403, "ACCOUNT_SUSPENDED");

        String noEmail = ticket(KAKAO.code((String) null, "민수"));
        String banned = newEmail();
        String token = verification(banned, "SIGNUP");
        bans.add(SignupBans.Kind.EMAIL, bans.emailHash(banned), later);
        assertError(kakaoSignup("MEMBER", noEmail, token, "민수"), 403, "ACCOUNT_SUSPENDED");
    }

    @Test
    void linksByPasswordOrVerificationToTheSameAccount() throws Exception {
        for (boolean byPassword : new boolean[] {true, false}) {
            String member = createMember();
            var user = FakeKakao.User.of(member, true, true);
            String ticket = ticket(KAKAO.code(user));
            var response = byPassword ? link("MEMBER", ticket, PASSWORD, null)
                    : link("MEMBER", ticket, null, verification(member, "SIGNUP"));
            response.andExpect(status().isOk()).andExpect(jsonPath("$.user.kakaoLinked").value(true));
            login(member, PASSWORD, "MEMBER", newIp()).andExpect(jsonPath("$.user.id").value((int) userId(member)));
            assertThat(kakaoTicket(KAKAO.code(user), "MEMBER").at("/session/user/id").asLong())
                    .isEqualTo(userId(member));
            assertError(link("MEMBER", ticket, PASSWORD, null), 400, "INVALID_KAKAO_TICKET");
        }
        String member = createMember();
        String ticket = ticket(KAKAO.code((String) null, "민수"));
        link("MEMBER", ticket, null, verification(member, "SIGNUP")).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(member));
    }

    @Test
    void linkNeedsExactlyOneProofMatchingTheTicket() throws Exception {
        String member = createMember();
        String ticket = ticket(KAKAO.code(member, "민수"));
        String token = verification(member, "SIGNUP");
        assertError(link("MEMBER", ticket, PASSWORD, token), 400, "INVALID_INPUT");
        assertError(link("MEMBER", ticket, null, null), 400, "INVALID_INPUT");
        assertError(link("MEMBER", ticket, null, verification(createMember(), "SIGNUP")),
                400, "INVALID_VERIFICATION");
        assertError(link("MEMBER", ticket(KAKAO.code((String) null, "민수")), PASSWORD, null), 400, "INVALID_INPUT");
    }

    @Test
    void wrongPasswordMissingAccountAndPasswordlessAccountFailAndCount() throws Exception {
        String wrong = createMember();
        String passwordless = createMember();
        jdbc.update("UPDATE users SET password_hash = NULL, kakao_id = ? WHERE email = ?", newIp(), passwordless);
        for (String email : List.of(wrong, passwordless, newEmail())) {
            String ticket = ticket(KAKAO.code(email.equals(passwordless) ? null : email, "민수"));
            String ip = newIp();
            if (email.equals(passwordless)) {
                // 비밀번호 확인에는 이메일이 필요해 티켓에 직접 넣는다.
                jdbc.update("UPDATE kakao_tickets SET email = ? WHERE token_hash = ?", email,
                        SecretValues.hash(ticket));
            }
            var body = fields("role", "MEMBER", "kakaoTicket", ticket, "password", "wrong-password");
            for (int i = 0; i < 10; i++) {
                assertError(call("/auth/kakao/link", body, ip), 401, "INVALID_CREDENTIALS");
            }
            // 연결에서 센 실패는 로그인에도 걸린다.
            assertError(login(email, PASSWORD, "MEMBER", ip), 429, "TOO_MANY_REQUESTS");
            assertError(call("/auth/kakao/link", body, ip), 429, "TOO_MANY_REQUESTS");
            assertThat(count("SELECT count(*) FROM kakao_tickets WHERE token_hash = ?", SecretValues.hash(ticket)))
                    .isOne();
        }
    }

    @Test
    void refusesSecondKakaoOrKakaoUsedElsewhere() throws Exception {
        String member = createMember();
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", newIp(), member);
        assertError(link("MEMBER", ticket(KAKAO.code(member, "민수")), PASSWORD, null),
                409, "KAKAO_ALREADY_LINKED");

        String other = createMember();
        var user = FakeKakao.User.of(other, true, true);
        String ticket = ticket(KAKAO.code(user));
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", Long.toString(user.id), createMember());
        assertError(link("MEMBER", ticket, PASSWORD, null), 409, "KAKAO_ALREADY_LINKED");
    }

    @Test
    void roleAndSuspensionAreCheckedOnlyAfterProof() throws Exception {
        String trainer = createTrainer();
        String ticket = ticket(KAKAO.code((String) null, "민수"));
        String token = verification(trainer, "SIGNUP");
        assertError(link("MEMBER", ticket, null, token), 409, "ROLE_MISMATCH");

        String member = createMember();
        String suspendedTicket = ticket(KAKAO.code(member, "민수"));
        suspend(member, null);
        assertError(link("MEMBER", suspendedTicket, "wrong-password", null), 401, "INVALID_CREDENTIALS");
        assertError(link("MEMBER", suspendedTicket, PASSWORD, null), 403, "ACCOUNT_SUSPENDED");
        assertThat(sessionCount(member)).isZero();
        assertThat(jdbc.queryForObject("SELECT kakao_id FROM users WHERE email = ?", String.class, member)).isNull();
    }

    @Test
    void secretsAreNotLogged(CapturedOutput output) throws Exception {
        String email = newEmail();
        String code = code(email, "SIGNUP");
        String token = body(verifyCode(email, "SIGNUP", code)).get("verificationToken").asString();
        JsonNode session = body(signup("MEMBER", token, "secret-password-77", "이름"));
        login(email, "wrong-secret-88", "MEMBER", newIp());
        String kakaoCode = KAKAO.code((String) null, "민수");
        String ticket = ticket(kakaoCode);
        kakaoLogin("secret-bad-code", "MEMBER");
        var broken = FakeKakao.User.of(null, null, null);
        broken.tokenStatus = 500;
        String brokenCode = KAKAO.code(broken);
        kakaoLogin(brokenCode, "MEMBER");

        assertThat(output.getAll())
                .doesNotContain("secret-password-77", "wrong-secret-88", token, ticket, kakaoCode, brokenCode,
                        "secret-bad-code", session.get("accessToken").asString(),
                        session.get("refreshToken").asString())
                .doesNotContainPattern("(?<![0-9.])" + code + "(?![0-9])");
    }
}
