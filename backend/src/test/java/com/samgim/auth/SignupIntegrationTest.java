package com.samgim.auth;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SignupIntegrationTest extends AccountTestSupport {
    @Autowired SignupBans bans;

    @Test
    void memberSignupStoresAccountAndAgreementsAndLogsIn() throws Exception {
        String email = newEmail();
        String token = verification(email, "SIGNUP");
        JsonNode response = body(signup("MEMBER", token, NEW_PASSWORD, "  김회원 ").andExpect(status().isCreated()));
        assertThat(response.at("/user/email").asString()).isEqualTo(email);
        assertThat(response.at("/user/name").asString()).isEqualTo("김회원");
        assertThat(response.at("/user/hasPassword").asBoolean()).isTrue();
        perform(get(PREFIX + "/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + response.get("accessToken").asString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
        var agreement = jdbc.queryForMap("SELECT * FROM user_agreements WHERE user_id = ?", userId(email));
        assertThat(agreement.get("terms_version")).isEqualTo("1.0");
        assertThat(agreement.get("privacy_version")).isEqualTo("1.0");
        assertThat(count("SELECT count(*) FROM email_verifications WHERE email = ? AND token_hash IS NOT NULL", email))
                .isZero();
        login(email, NEW_PASSWORD, "MEMBER", newIp()).andExpect(status().isOk());
    }

    @Test
    void trainerSignupCreatesPendingProfile() throws Exception {
        String email = newEmail();
        signup("TRAINER", verification(email, "SIGNUP"), NEW_PASSWORD, "박코치").andExpect(status().isCreated());
        var profile = jdbc.queryForMap("SELECT * FROM trainer_profiles WHERE user_id = ?", userId(email));
        assertThat(profile.get("approval_status")).isEqualTo("PENDING");
        assertThat(profile.get("is_available")).isEqualTo(false);
        assertThat(profile.get("application_code").toString()).matches("[A-Z0-9]{10}");
    }

    @Test
    void checksPasswordLength() throws Exception {
        String email = newEmail();
        String token = verification(email, "SIGNUP");
        assertError(signup("MEMBER", token, "1234567", "이름"), 400, "INVALID_INPUT");
        assertError(signup("MEMBER", token, "a".repeat(73), "이름"), 400, "INVALID_INPUT");
        // 한글은 3바이트라 24자가 72바이트다.
        assertError(signup("MEMBER", token, "가".repeat(24) + "a", "이름"), 400, "INVALID_INPUT");
        signup("MEMBER", token, "12345678", "이름").andExpect(status().isCreated());
        signup("MEMBER", verification(newEmail(), "SIGNUP"), "가".repeat(24), "이름").andExpect(status().isCreated());
    }

    @Test
    void checksNameRoleAndAgreements() throws Exception {
        String email = newEmail();
        String token = verification(email, "SIGNUP");
        for (String name : List.of("   ", "가".repeat(51), "a\0b")) {
            assertError(signup("MEMBER", token, NEW_PASSWORD, name), 400, "INVALID_INPUT");
        }
        assertError(signup(null, token, NEW_PASSWORD, "이름"), 400, "INVALID_INPUT");
        assertError(signup("ADMIN", token, NEW_PASSWORD, "이름"), 400, "INVALID_INPUT");
        for (Object agreements : new Object[] {
                null,
                fields("termsVersion", "0.9", "privacyVersion", "1.0", "over14", true),
                fields("termsVersion", "1.0", "privacyVersion", "2.0", "over14", true),
                fields("privacyVersion", "1.0", "over14", true),
                fields("termsVersion", "1.0", "over14", true),
                fields("termsVersion", "1.0", "privacyVersion", "1.0", "over14", false),
                fields("termsVersion", "1.0", "privacyVersion", "1.0", "over14", "true"),
                fields("termsVersion", "1.0", "privacyVersion", "1.0")}) {
            assertError(call("/auth/signup", fields("role", "MEMBER", "verificationToken", token,
                    "password", NEW_PASSWORD, "name", "이름", "agreements", agreements)), 400, "INVALID_INPUT");
        }
        signup("MEMBER", token, NEW_PASSWORD, "가".repeat(50)).andExpect(status().isCreated());
    }

    @Test
    void rejectsWrongExpiredUsedAndOtherPurposeTokens() throws Exception {
        assertError(signup("MEMBER", "wrong", NEW_PASSWORD, "이름"), 400, "INVALID_VERIFICATION");

        String email = newEmail();
        String expired = verification(email, "SIGNUP");
        jdbc.update("UPDATE email_verifications SET token_expires_at = now() WHERE email = ?", email);
        assertError(signup("MEMBER", expired, NEW_PASSWORD, "이름"), 400, "INVALID_VERIFICATION");

        String member = createMember();
        String reset = verification(member, "PASSWORD_RESET");
        assertError(signup("MEMBER", reset, NEW_PASSWORD, "이름"), 400, "INVALID_VERIFICATION");

        String used = verification(newEmail(), "SIGNUP");
        signup("MEMBER", used, NEW_PASSWORD, "이름").andExpect(status().isCreated());
        assertError(signup("MEMBER", used, NEW_PASSWORD, "이름"), 400, "INVALID_VERIFICATION");
    }

    @Test
    void registeredEmailConflictsAndKeepsTheToken() throws Exception {
        String member = createMember();
        String token = verification(member, "SIGNUP");
        assertError(signup("TRAINER", token, NEW_PASSWORD, "이름"), 409, "EMAIL_ALREADY_USED");
        assertError(signup("TRAINER", token, NEW_PASSWORD, "이름"), 409, "EMAIL_ALREADY_USED");

        jdbc.update("UPDATE users SET password_hash = NULL, kakao_id = ? WHERE email = ?", newIp(), member);
        assertError(signup("MEMBER", token, NEW_PASSWORD, "이름"), 409, "EMAIL_ALREADY_USED");
    }

    @Test
    void concurrentSignupsCreateOneAccount() throws Exception {
        for (int round = 0; round < 3; round++) {
            String email = newEmail();
            var tokens = new java.util.concurrent.ConcurrentLinkedQueue<>(
                    List.of(verification(email, "SIGNUP"), verification(email, "SIGNUP")));
            assertThat(race(2, unchecked(() -> signup("MEMBER", tokens.poll(), NEW_PASSWORD, "이름"))))
                    .containsExactly(201, 409);
            assertThat(count("SELECT count(*) FROM users WHERE email = ?", email)).isOne();

            String other = newEmail();
            String token = verification(other, "SIGNUP");
            assertThat(race(2, unchecked(() -> signup("TRAINER", token, NEW_PASSWORD, "이름"))))
                    .containsExactly(201, 400);
            assertThat(count("SELECT count(*) FROM users WHERE email = ?", other)).isOne();
            // 트레이너 목록을 세는 다른 테스트에 남지 않게 한다.
            jdbc.update("UPDATE trainer_profiles SET approval_status = 'PENDING' WHERE user_id = ?", userId(other));
        }
    }

    @Test
    void bannedEmailCannotSignUpUntilTheBanExpires() throws Exception {
        String email = newEmail();
        bans.add(SignupBans.Kind.EMAIL, bans.emailHash(email), Instant.now().plus(1, ChronoUnit.DAYS));
        String token = verification(email, "SIGNUP");
        JsonNode error = body(assertError(signup("MEMBER", token, NEW_PASSWORD, "이름"), 403, "ACCOUNT_SUSPENDED"));
        assertThat(error.get("message").asString()).doesNotContain("사유");
        jdbc.update("UPDATE signup_bans SET expires_at = now() - interval '1 second' WHERE value_hash = ?",
                bans.emailHash(email));
        signup("MEMBER", token, NEW_PASSWORD, "이름").andExpect(status().isCreated());
    }
}
