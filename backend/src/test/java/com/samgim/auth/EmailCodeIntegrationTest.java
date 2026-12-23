package com.samgim.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class EmailCodeIntegrationTest extends AccountTestSupport {
    @Test
    void sendsSixDigitCodeAndStoresOnlyItsHmac() throws Exception {
        String email = newEmail();
        String code = code(email, "SIGNUP");
        assertThat(code).matches("\\d{6}");
        var row = jdbc.queryForMap("SELECT * FROM email_verifications WHERE email = ?", email);
        assertThat(row.get("code_hash").toString()).hasSize(64);
        assertThat(row.values()).noneMatch(value -> code.equals(String.valueOf(value)));
    }

    @Test
    void validatesAndNormalizesInput() throws Exception {
        for (var body : List.of(
                fields("email", "not-an-email", "purpose", "SIGNUP"),
                fields("email", "a".repeat(250) + "@example.com", "purpose", "SIGNUP"),
                fields("email", newEmail(), "purpose", null),
                fields("email", newEmail()),
                fields("email", newEmail(), "purpose", "OTHER"),
                fields("email", null, "purpose", "SIGNUP"))) {
            assertError(call("/auth/email-codes", body), 400, "INVALID_INPUT");
        }
        String email = newEmail();
        requestCode("  " + email.toUpperCase() + " ", "SIGNUP").andExpect(status().isNoContent());
        assertThat(count("SELECT count(*) FROM email_verifications WHERE email = ?", email)).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSWORD_RESET", "WITHDRAW"})
    void unknownEmailGetsNoMailForResetAndWithdraw(String purpose) throws Exception {
        String email = newEmail();
        requestCode(email, purpose).andExpect(status().isNoContent());
        verify(mail, after(300).never()).send(any(SimpleMailMessage.class));
        // 없는 이메일도 있는 이메일과 같은 때에 429가 난다.
        assertError(requestCode(email, purpose), 429, "TOO_MANY_REQUESTS");
        String member = createMember();
        requestCode(member, purpose).andExpect(status().isNoContent());
        assertError(requestCode(member, purpose), 429, "TOO_MANY_REQUESTS");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SIGNUP", "PASSWORD_RESET", "WITHDRAW"})
    void adminsGetNoMail(String purpose) throws Exception {
        requestCode(createAdmin(), purpose).andExpect(status().isNoContent());
        verify(mail, after(300).never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void registeredEmailStillGetsSignupMail() throws Exception {
        assertThat(code(createMember(), "SIGNUP")).hasSize(6);
    }

    @Test
    void limitsResendAcrossPurposes() throws Exception {
        String email = createMember();
        requestCode(email, "SIGNUP").andExpect(status().isNoContent());
        assertError(requestCode(email, "PASSWORD_RESET"), 429, "TOO_MANY_REQUESTS");
        ageCodes(email);
        requestCode(email, "PASSWORD_RESET").andExpect(status().isNoContent());
    }

    @Test
    void allowsFivePerHourPerEmail() throws Exception {
        String email = newEmail();
        for (int i = 0; i < 5; i++) {
            ageCodes(email);
            requestCode(email, "SIGNUP").andExpect(status().isNoContent());
        }
        ageCodes(email);
        assertError(requestCode(email, "SIGNUP"), 429, "TOO_MANY_REQUESTS");
        jdbc.update("UPDATE email_verifications SET created_at = created_at - interval '1 hour' WHERE email = ?", email);
        requestCode(email, "SIGNUP").andExpect(status().isNoContent());
    }

    @Test
    void allowsTwentyPerHourPerIp() throws Exception {
        String ip = newIp();
        for (int i = 0; i < 20; i++) {
            call("/auth/email-codes", fields("email", newEmail(), "purpose", "SIGNUP"), ip)
                    .andExpect(status().isNoContent());
        }
        String email = newEmail();
        assertError(call("/auth/email-codes", fields("email", email, "purpose", "SIGNUP"), ip),
                429, "TOO_MANY_REQUESTS");
        assertThat(count("SELECT count(*) FROM email_verifications WHERE email = ?", email)).isZero();
    }

    @Test
    void concurrentRequestsForOneEmailSendOnce() throws Exception {
        for (int round = 0; round < 3; round++) {
            String email = newEmail();
            assertThat(race(2, unchecked(() -> requestCode(email, "SIGNUP")))).containsExactly(204, 429);
        }
    }

    @Test
    void newCodeReplacesOnlyTheSamePurpose() throws Exception {
        String email = createMember();
        String reset = code(email, "PASSWORD_RESET");
        String old = code(email, "SIGNUP");
        String latest = code(email, "SIGNUP");
        if (!old.equals(latest)) {
            assertError(verifyCode(email, "SIGNUP", old), 400, "INVALID_CODE");
        }
        verifyCode(email, "SIGNUP", latest).andExpect(status().isOk());
        // 최신 번호의 행이 쓰여 없어져도 이전 번호는 되살아나지 않는다.
        jdbc.update("DELETE FROM email_verifications WHERE email = ? AND verified_at IS NOT NULL", email);
        assertError(verifyCode(email, "SIGNUP", old), 400, "INVALID_CODE");
        verifyCode(email, "PASSWORD_RESET", reset).andExpect(status().isOk());
    }

    @Test
    void mailFailureIsHiddenAndNotLogged(CapturedOutput output) throws Exception {
        String email = newEmail();
        var sent = new java.util.concurrent.atomic.AtomicReference<SimpleMailMessage>();
        doAnswer(invocation -> {
            sent.set(invocation.getArgument(0));
            throw new MailSendException("failed " + email + " " + sent.get().getText());
        }).when(mail).send(any(SimpleMailMessage.class));
        requestCode(email, "SIGNUP").andExpect(status().isNoContent());
        await().atMost(Duration.ofSeconds(5)).until(() -> output.getAll().contains("인증번호 메일을 보내지 못했습니다"));
        assertThat(output.getAll()).doesNotContain(email).doesNotContain("인증번호: ");
    }

    @Test
    void verificationReturnsTokenAndAccountSummary() throws Exception {
        String email = newEmail();
        String code = code(email, "SIGNUP");
        JsonNode response = body(verifyCode(email, "SIGNUP", code).andExpect(status().isOk())
                .andExpect(jsonPath("$.account").value((Object) null)));
        String token = response.get("verificationToken").asString();
        assertThat(Instant.parse(response.get("expiresAt").asString()))
                .isBetween(Instant.now().plus(Duration.ofMinutes(29)), Instant.now().plus(Duration.ofMinutes(30)));
        var row = jdbc.queryForMap("SELECT * FROM email_verifications WHERE email = ?", email);
        assertThat(row.get("token_hash").toString()).hasSize(64).isNotEqualTo(token);

        String trainer = createTrainer();
        verifyCode(trainer, "SIGNUP", code(trainer, "SIGNUP"))
                .andExpect(jsonPath("$.account.role").value("TRAINER"))
                .andExpect(jsonPath("$.account.hasPassword").value(true))
                .andExpect(jsonPath("$.account.kakaoLinked").value(false));
        jdbc.update("UPDATE users SET password_hash = NULL, kakao_id = ? WHERE email = ?", newIp(), trainer);
        verifyCode(trainer, "PASSWORD_RESET", code(trainer, "PASSWORD_RESET"))
                .andExpect(jsonPath("$.account.hasPassword").value(false))
                .andExpect(jsonPath("$.account.kakaoLinked").value(true));
    }

    @Test
    void rejectsWrongExpiredUnsentOtherPurposeAndReusedCodes() throws Exception {
        String email = createMember();
        assertError(verifyCode(email, "SIGNUP", "000000"), 400, "INVALID_CODE");
        String code = code(email, "SIGNUP");
        assertError(verifyCode(email, "SIGNUP", wrong(code)), 400, "INVALID_CODE");
        assertError(verifyCode(email, "PASSWORD_RESET", code), 400, "INVALID_CODE");
        verifyCode(email, "SIGNUP", code).andExpect(status().isOk());
        assertError(verifyCode(email, "SIGNUP", code), 400, "INVALID_CODE");

        String expired = code(email, "SIGNUP");
        jdbc.update("UPDATE email_verifications SET expires_at = now() - interval '1 second' WHERE email = ?", email);
        assertError(verifyCode(email, "SIGNUP", expired), 400, "INVALID_CODE");
    }

    @Test
    void fiveWrongAttemptsBlockTheCode() throws Exception {
        String email = newEmail();
        String code = code(email, "SIGNUP");
        for (int i = 0; i < 4; i++) {
            assertError(verifyCode(email, "SIGNUP", wrong(code)), 400, "INVALID_CODE");
        }
        assertThat(failures(email)).isEqualTo(4);
        verifyCode(email, "SIGNUP", code).andExpect(status().isOk());

        String next = code(email, "SIGNUP");
        for (int i = 0; i < 5; i++) {
            assertError(verifyCode(email, "SIGNUP", wrong(next)), 400, "INVALID_CODE");
        }
        assertError(verifyCode(email, "SIGNUP", next), 400, "INVALID_CODE");
    }

    @Test
    void concurrentGuessesCannotExceedFive() throws Exception {
        String email = newEmail();
        String code = code(email, "SIGNUP");
        assertThat(race(10, unchecked(() -> verifyCode(email, "SIGNUP", wrong(code))))).containsOnly(400);
        assertThat(failures(email)).isEqualTo(5);
        assertError(verifyCode(email, "SIGNUP", code), 400, "INVALID_CODE");
    }

    @Test
    void concurrentCorrectCodeSucceedsOnce() throws Exception {
        for (int round = 0; round < 3; round++) {
            String email = newEmail();
            String code = code(email, "SIGNUP");
            assertThat(race(2, unchecked(() -> verifyCode(email, "SIGNUP", code)))).containsExactly(200, 400);
        }
    }

    @Test
    void malformedCodesAreNotCounted() throws Exception {
        String email = newEmail();
        String code = code(email, "SIGNUP");
        for (String malformed : List.of("12345", "1234567", "abcdef", "")) {
            assertError(verifyCode(email, "SIGNUP", malformed), 400, "INVALID_INPUT");
        }
        assertThat(failures(email)).isZero();
        verifyCode(email, "SIGNUP", code).andExpect(status().isOk());
    }

    private int failures(String email) {
        return count("SELECT max(failed_attempts) FROM email_verifications WHERE email = ?", email);
    }

    private static String wrong(String code) {
        return "%06d".formatted((Integer.parseInt(code) + 1) % 1_000_000);
    }
}
