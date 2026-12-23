package com.samgim.auth;

import java.util.Locale;

import com.samgim.common.Role;
import com.samgim.common.StrictString;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
class AccountController {
    private static final String PURPOSES = "SIGNUP|PASSWORD_RESET|WITHDRAW";

    private final EmailVerifications verifications;
    private final AccountService accounts;

    AccountController(EmailVerifications verifications, AccountService accounts) {
        this.verifications = verifications;
        this.accounts = accounts;
    }

    @PostMapping("/auth/email-codes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void sendCode(@Valid @RequestBody EmailCodeRequest request, HttpServletRequest servlet) {
        verifications.send(request.email(), EmailVerifications.Purpose.valueOf(request.purpose()),
                servlet.getRemoteAddr());
    }

    @PostMapping("/auth/email-codes/verify")
    EmailVerifications.Verified verify(@Valid @RequestBody VerifyRequest request) {
        return verifications.verify(request.email(), EmailVerifications.Purpose.valueOf(request.purpose()),
                request.code());
    }

    @PostMapping("/auth/signup")
    @ResponseStatus(HttpStatus.CREATED)
    LoginResponse signup(@Valid @RequestBody SignupRequest request) {
        return accounts.signup(Role.valueOf(request.role()), request.verificationToken(), request.password(),
                request.name(), request.agreements());
    }

    @PostMapping("/auth/password-reset")
    LoginResponse resetPassword(@Valid @RequestBody PasswordResetRequest request) {
        return accounts.resetPassword(request.verificationToken(), request.newPassword());
    }

    private static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    record EmailCodeRequest(
            @NotBlank(message = "이메일을 입력해 주세요.")
            @Email(message = "이메일 형식이 아닙니다.")
            @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
            @JsonDeserialize(using = StrictString.class)
            String email,
            @NotNull(message = "용도를 보내 주세요.")
            @Pattern(regexp = PURPOSES, message = "알 수 없는 용도입니다.")
            @JsonDeserialize(using = StrictString.class)
            String purpose) {
        EmailCodeRequest {
            email = normalize(email);
        }
    }

    record VerifyRequest(
            @NotBlank(message = "이메일을 입력해 주세요.")
            @Email(message = "이메일 형식이 아닙니다.")
            @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
            @JsonDeserialize(using = StrictString.class)
            String email,
            @NotNull(message = "용도를 보내 주세요.")
            @Pattern(regexp = PURPOSES, message = "알 수 없는 용도입니다.")
            @JsonDeserialize(using = StrictString.class)
            String purpose,
            @NotNull(message = "인증번호를 입력해 주세요.")
            @Pattern(regexp = "[0-9]{6}", message = "인증번호는 6자리 숫자입니다.")
            @JsonDeserialize(using = StrictString.class)
            String code) {
        VerifyRequest {
            email = normalize(email);
        }
    }

    record SignupRequest(
            @NotNull(message = "역할을 선택해 주세요.")
            @Pattern(regexp = "MEMBER|TRAINER", message = "역할은 MEMBER 또는 TRAINER여야 합니다.")
            @JsonDeserialize(using = StrictString.class)
            String role,
            @NotBlank(message = "이메일 인증을 해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String verificationToken,
            @NotNull(message = "비밀번호를 입력해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String password,
            @NotNull(message = "이름을 입력해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String name,
            @NotNull(message = "약관에 동의해 주세요.")
            @Valid
            AccountInput.Agreements agreements) {}

    record PasswordResetRequest(
            @NotBlank(message = "이메일 인증을 해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String verificationToken,
            @NotNull(message = "새 비밀번호를 입력해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String newPassword) {}
}
