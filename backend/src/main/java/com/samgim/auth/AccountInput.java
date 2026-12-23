package com.samgim.auth;

import java.nio.charset.StandardCharsets;

import com.samgim.common.InvalidInput;
import com.samgim.common.StrictString;
import com.samgim.common.Texts;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 가입과 재설정이 함께 쓰는 입력 조건. */
final class AccountInput {
    private AccountInput() {}

    static void requireNewPassword(String field, String password) {
        if (Texts.length(password) < 8 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw InvalidInput.field(field, "비밀번호는 8자 이상, UTF-8 기준 72바이트 이하여야 합니다.");
        }
    }

    static String requireName(String name) {
        String stripped = name.strip();
        if (stripped.isEmpty() || Texts.length(stripped) > 50 || Texts.hasNul(stripped)) {
            throw InvalidInput.field("name", "이름은 1~50자여야 합니다.");
        }
        return stripped;
    }

    record Agreements(
            @NotNull(message = "이용약관에 동의해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String termsVersion,
            @NotNull(message = "개인정보 처리방침에 동의해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String privacyVersion,
            @NotNull(message = "14세 이상만 가입할 수 있어요.")
            @AssertTrue(message = "14세 이상만 가입할 수 있어요.")
            @JsonDeserialize(using = StrictBoolean.class)
            Boolean over14) {}

    static final class StrictBoolean extends ValueDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_TRUE) && !parser.hasToken(JsonToken.VALUE_FALSE)) {
                return context.reportInputMismatch(Boolean.class, "true 또는 false를 입력해 주세요.");
            }
            return parser.getBooleanValue();
        }
    }
}
