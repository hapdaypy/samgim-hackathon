package com.samgim.call;

import java.util.regex.Pattern;

import com.samgim.common.Exercise;
import com.samgim.common.InvalidInput;
import com.samgim.common.StrictInteger;
import com.samgim.common.StrictLong;
import com.samgim.common.StrictString;
import com.samgim.common.Texts;
import tools.jackson.databind.annotation.JsonDeserialize;

record CreateCallRequest(
        CallMode mode,
        @JsonDeserialize(using = StrictLong.class) Long trainerId,
        Exercise exercise,
        @JsonDeserialize(using = StrictLong.class) Long analysisId,
        @JsonDeserialize(using = StrictString.class) String message,
        @JsonDeserialize(using = StrictString.class) String clientRequestId,
        @JsonDeserialize(using = StrictInteger.class) Integer credits) {
    private static final int MAX_AUTO_CREDITS = 1_000_000;
    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** 검사에 통과하면 저장할 값으로 다듬은 요청을 돌려준다. */
    CreateCallRequest validated() {
        if (mode == null) {
            throw InvalidInput.field("mode", "요청 방식을 선택해 주세요.");
        }
        if (mode == CallMode.DIRECT) {
            if (trainerId == null) {
                throw InvalidInput.field("trainerId", "트레이너를 선택해 주세요.");
            }
            if (exercise != null) {
                throw InvalidInput.field("exercise", "종목은 자동 매칭에서만 선택할 수 있습니다.");
            }
        } else if (trainerId != null) {
            throw InvalidInput.field("trainerId", "자동 매칭에서는 트레이너를 지정할 수 없습니다.");
        }
        if (clientRequestId == null || !UUID_FORMAT.matcher(clientRequestId).matches()) {
            throw InvalidInput.field("clientRequestId", "요청 ID는 UUID여야 합니다.");
        }
        if (credits == null || credits < 0 || mode == CallMode.AUTO && credits > MAX_AUTO_CREDITS) {
            throw InvalidInput.field("credits", "크레딧은 0 이상의 정수여야 합니다. 자동 매칭은 1,000,000 이하입니다.");
        }
        String text = message == null || message.isBlank() ? null : message;
        if (text != null && (Texts.length(text) > 500 || Texts.hasNul(text))) {
            throw InvalidInput.field("message", "메시지는 500자 이하로 입력해 주세요.");
        }
        return new CreateCallRequest(mode, trainerId, exercise, analysisId, text, clientRequestId, credits);
    }
}
