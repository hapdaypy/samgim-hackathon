package com.samgim.auth;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.samgim.common.StrictString;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

record LoginRequest(
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "이메일 형식이 아닙니다.")
        @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
        @JsonDeserialize(using = StrictString.class)
        String email,
        @NotBlank(message = "비밀번호를 입력해 주세요.")
        @BcryptLength
        @JsonDeserialize(using = StrictString.class)
        String password,
        @NotNull(message = "역할을 선택해 주세요.")
        @Pattern(regexp = "MEMBER|TRAINER", message = "역할은 MEMBER 또는 TRAINER여야 합니다.")
        @JsonDeserialize(using = StrictString.class)
        String role) {

    LoginRequest {
        if (email != null) {
            email = email.trim().toLowerCase(Locale.ROOT);
        }
    }

    @Target(FIELD)
    @Retention(RUNTIME)
    @Constraint(validatedBy = BcryptLengthValidator.class)
    @interface BcryptLength {
        String message() default "비밀번호는 UTF-8 기준 72바이트 이하여야 합니다.";
        Class<?>[] groups() default {};
        Class<? extends Payload>[] payload() default {};
    }

    public static class BcryptLengthValidator implements ConstraintValidator<BcryptLength, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || value.getBytes(StandardCharsets.UTF_8).length <= 72;
        }
    }
}
