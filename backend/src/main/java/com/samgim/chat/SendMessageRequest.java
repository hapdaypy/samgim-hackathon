package com.samgim.chat;

import java.util.regex.Pattern;

import com.samgim.common.InvalidInput;
import com.samgim.common.StrictInteger;
import com.samgim.common.StrictLong;
import com.samgim.common.StrictString;
import com.samgim.common.Texts;
import tools.jackson.databind.annotation.JsonDeserialize;

record SendMessageRequest(
        @JsonDeserialize(using = StrictString.class) String clientMessageId,
        @JsonDeserialize(using = StrictString.class) String text,
        @JsonDeserialize(using = StrictLong.class) Long videoId,
        @JsonDeserialize(using = StrictLong.class) Long analysisId,
        Target target) {
    private static final int MAX_TEXT_LENGTH = 2000;
    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** 본문만으로 알 수 있는 검사를 하고, 공백뿐인 text는 없는 것으로 바꾼 요청을 돌려준다. */
    SendMessageRequest validated() {
        if (clientMessageId == null || !UUID_FORMAT.matcher(clientMessageId).matches()) {
            throw InvalidInput.field("clientMessageId", "메시지 ID는 UUID여야 합니다.");
        }
        if (text != null && (Texts.length(text) > MAX_TEXT_LENGTH || Texts.hasNul(text))) {
            throw InvalidInput.field("text", "내용은 2000자 이하로 입력해 주세요.");
        }
        requirePositive("videoId", videoId);
        requirePositive("analysisId", analysisId);
        String content = text == null || text.isBlank() ? null : text;
        return new SendMessageRequest(clientMessageId, content, videoId, analysisId, target);
    }

    static void requirePositive(String field, Long id) {
        if (id != null && id < 1) {
            throw InvalidInput.field(field, "1 이상의 정수를 입력해 주세요.");
        }
    }

    record Target(
            @JsonDeserialize(using = StrictLong.class) Long videoId,
            @JsonDeserialize(using = StrictInteger.class) Integer timeMs) {}
}
