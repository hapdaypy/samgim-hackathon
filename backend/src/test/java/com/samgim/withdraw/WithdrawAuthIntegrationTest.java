package com.samgim.withdraw;

import java.time.Duration;
import java.time.Instant;

import com.samgim.auth.SignupBans;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 입력, 인증, 횟수 제한, 재가입. */
class WithdrawAuthIntegrationTest extends WithdrawTestSupport {
    @Autowired SignupBans bans;

    private boolean exists(String email) {
        return number("SELECT count(*) FROM users WHERE email = ?", email) == 1;
    }

    @Test
    void withdrawsWithPasswordOrWithdrawToken() throws Exception {
        String byPassword = createMember();
        withdraw(byPassword).andExpect(status().isNoContent());
        assertThat(exists(byPassword)).isFalse();

        String byToken = createTrainer();
        as(byToken, json(post(WITHDRAW), tokenBody(verification(byToken, "WITHDRAW"))))
                .andExpect(status().isNoContent());
        assertThat(exists(byToken)).isFalse();
        assertThat(number("SELECT count(*) FROM email_verifications WHERE email = ?", byToken)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"password\": null, \"verificationToken\": null}",
            "{\"password\": \"password\", \"verificationToken\": \"x\"}", "{\"password\": 1}"})
    void needsExactlyOneCredential(String body) throws Exception {
        String member = createMember();
        assertError(as(member, json(post(WITHDRAW), body)), 400, "INVALID_INPUT");
        assertThat(exists(member)).isTrue();
    }

    @Test
    void rejectsWrongExpiredOrForeignTokens() throws Exception {
        String member = createMember();
        String other = createMember();
        String expired = verification(member, "WITHDRAW");
        jdbc.update("UPDATE email_verifications SET token_expires_at = now() - interval '1 second' WHERE email = ?",
                member);
        for (String token : new String[] {"unknown", expired, verification(member, "PASSWORD_RESET"),
                verification(other, "WITHDRAW")}) {
            assertError(as(member, json(post(WITHDRAW), tokenBody(token))), 400, "INVALID_VERIFICATION");
        }
        assertThat(exists(member)).isTrue();
        assertThat(exists(other)).isTrue();
    }

    @Test
    void wrongPasswordOrNoPasswordIsInvalidCredentials() throws Exception {
        String member = createMember();
        assertError(as(member, json(post(WITHDRAW), "{\"password\": \"wrong\"}")), 401, "INVALID_CREDENTIALS");
        jdbc.update("UPDATE users SET password_hash = NULL, kakao_id = ? WHERE email = ?",
                Long.toString(userId(member) + 900_000), member);
        assertError(withdraw(member), 401, "INVALID_CREDENTIALS");
        assertThat(exists(member)).isTrue();
    }

    @Test
    void passwordFailuresAreCountedAcrossAllFourPaths() throws Exception {
        String member = createMember();
        String ip = ip();
        String token = accessToken(member);
        jdbc.update("""
                INSERT INTO kakao_tickets (token_hash, kakao_id, email, expires_at)
                VALUES (?, ?, ?, now() + interval '30 minutes')
                """, sha256(member), "777" + userId(member), member);
        String login = "{\"email\": \"%s\", \"password\": \"wrong\", \"role\": \"MEMBER\"}".formatted(member);
        String link = "{\"role\": \"MEMBER\", \"kakaoTicket\": \"%s\", \"password\": \"wrong\"}".formatted(member);
        String admin = "{\"email\": \"%s\", \"password\": \"wrong\"}".formatted(member);

        for (int i = 0; i < 10; i++) {
            var request = switch (i % 4) {
                case 0 -> json(post(PREFIX + "/auth/login"), login);
                case 1 -> json(post(PREFIX + "/auth/kakao/link"), link);
                case 2 -> json(post(PREFIX + "/admin/auth/login"), admin);
                default -> bearer(json(post(WITHDRAW), "{\"password\": \"wrong\"}"), token);
            };
            assertError(perform(request.with(servlet -> {
                servlet.setRemoteAddr(ip);
                return servlet;
            })), 401, "INVALID_CREDENTIALS");
        }
        // 맞는 비밀번호도 막힌다.
        assertError(perform(bearer(json(post(WITHDRAW), WITH_PASSWORD), token).with(servlet -> {
            servlet.setRemoteAddr(ip);
            return servlet;
        })), 429, "TOO_MANY_REQUESTS");
        assertThat(exists(member)).isTrue();
    }

    @Test
    void withoutLoginOnlySuspendedAccountsWithAToken() throws Exception {
        String member = createMember();
        assertError(withdrawWithoutLogin(tokenBody(verification(member, "WITHDRAW"))), 401, "UNAUTHORIZED");
        assertError(withdrawWithoutLogin(WITH_PASSWORD), 401, "UNAUTHORIZED");
        assertError(withdrawWithoutLogin(tokenBody("unknown")), 400, "INVALID_VERIFICATION");
        assertError(withdrawWithoutLogin("{}"), 400, "INVALID_INPUT");

        suspend(member, Instant.now().plus(Duration.ofDays(3)));
        assertError(withdrawWithoutLogin(WITH_PASSWORD), 401, "UNAUTHORIZED");
        withdrawWithoutLogin(tokenBody(verification(member, "WITHDRAW"))).andExpect(status().isNoContent());
        assertThat(exists(member)).isFalse();
    }

    @Test
    void endedSuspensionCountsAsActive() throws Exception {
        String member = createMember();
        suspend(member, Instant.now().minusSeconds(1));
        assertError(withdrawWithoutLogin(tokenBody(verification(member, "WITHDRAW"))), 401, "UNAUTHORIZED");
        withdraw(member).andExpect(status().isNoContent());
        assertThat(number("SELECT count(*) FROM signup_bans")).isZero();
    }

    @Test
    void adminsCannotWithdraw() throws Exception {
        String admin = createAdmin();
        assertError(withdraw(admin), 403, "FORBIDDEN");
        assertError(withdrawWithoutLogin(tokenBody(verification(admin, "WITHDRAW"))), 400, "INVALID_VERIFICATION");
        assertThat(exists(admin)).isTrue();
    }

    @Test
    void endedOrExpiredBearerIsRejectedEvenWithAValidToken() throws Exception {
        String member = createMember();
        String ended = accessToken(member);
        jdbc.update("DELETE FROM auth_sessions WHERE user_id = ?", userId(member));
        String expired = accessToken(member);
        jdbc.update("UPDATE auth_sessions SET expires_at = now() - interval '1 second' WHERE user_id = ?",
                userId(member));
        suspend(member, null);
        String token = verification(member, "WITHDRAW");
        for (String bearer : new String[] {ended, expired, "not-a-token"}) {
            assertError(perform(bearer(json(post(WITHDRAW), tokenBody(token)), bearer)), 401, "UNAUTHORIZED");
        }
        assertThat(exists(member)).isTrue();
    }

    @Test
    void suspendedWithdrawalBansTheRemainingPeriodWithoutRawValues() throws Exception {
        String member = createMember();
        String kakaoId = "555" + userId(member);
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", kakaoId, member);
        Instant until = Instant.now().plus(Duration.ofDays(5));
        suspend(member, until);
        withdrawWithoutLogin(tokenBody(verification(member, "WITHDRAW"))).andExpect(status().isNoContent());

        assertThat(bans.isBanned(member, null)).isTrue();
        assertThat(bans.isBanned(null, kakaoId)).isTrue();
        assertThat(number("SELECT count(*) FROM signup_bans WHERE expires_at BETWEEN ?::timestamptz - "
                + "interval '1 second' AND ?::timestamptz", until.toString(), until.toString())).isEqualTo(2);
        assertThat(number("SELECT count(*) FROM signup_bans WHERE value_hash IN (?, ?) OR length(value_hash) <> 64",
                member, kakaoId)).isZero();
    }

    @Test
    void indefiniteSuspensionBansAYearAndKeepsTheLaterExpiry() throws Exception {
        String indefinite = createMember();
        suspend(indefinite, null);
        String later = createMember();
        suspend(later, Instant.now().plus(Duration.ofDays(1)));
        Instant existing = Instant.now().plus(Duration.ofDays(30));
        bans.add(SignupBans.Kind.EMAIL, bans.emailHash(later), existing);
        for (String member : new String[] {indefinite, later}) {
            withdrawWithoutLogin(tokenBody(verification(member, "WITHDRAW"))).andExpect(status().isNoContent());
        }
        assertThat(number("SELECT count(*) FROM signup_bans WHERE value_hash = ? "
                + "AND expires_at > now() + interval '364 days'", bans.emailHash(indefinite))).isOne();
        assertThat(number("SELECT count(*) FROM signup_bans WHERE value_hash = ? "
                + "AND expires_at BETWEEN now() + interval '29 days' AND now() + interval '31 days'",
                bans.emailHash(later))).isOne();
    }

    @Test
    void sameEmailCanSignUpAgainWithoutOldData() throws Exception {
        String member = member();
        analysis(member);
        long oldId = userId(member);
        withdraw(member).andExpect(status().isNoContent());

        perform(json(post(PREFIX + "/auth/signup"), """
                {"role": "MEMBER", "verificationToken": "%s", "password": "password-123", "name": "다시",
                 "agreements": {"termsVersion": "1.0", "privacyVersion": "1.0", "over14": true}}
                """.formatted(verification(member, "SIGNUP")))).andExpect(status().isCreated());
        assertThat(userId(member)).isNotEqualTo(oldId);
        assertThat(number("SELECT count(*) FROM analyses WHERE user_id = ?", userId(member))).isZero();
        assertThat(number("SELECT count(*) FROM credit_wallets WHERE member_id = ?", userId(member))).isZero();
    }

    @Test
    void linkedKakaoLeavesAnUnlinkJob() throws Exception {
        String member = createMember();
        String kakaoId = "444" + userId(member);
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", kakaoId, member);
        // 카카오는 커밋한 뒤 따로 부르므로 응답과 상관없다. 테스트의 카카오 주소에는 아무것도 없다.
        withdraw(member).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT target FROM cleanup_jobs WHERE kind = 'KAKAO_UNLINK'", String.class))
                .isEqualTo(kakaoId);
    }
}
