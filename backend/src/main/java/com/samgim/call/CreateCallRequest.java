package com.samgim.call;

import com.samgim.common.Exercise;
import com.samgim.common.InvalidInput;
import com.samgim.common.StrictLong;
import com.samgim.common.StrictString;
import com.samgim.common.Texts;
import tools.jackson.databind.annotation.JsonDeserialize;

record CreateCallRequest(
        CallMode mode,
        @JsonDeserialize(using = StrictLong.class) Long trainerId,
        Exercise exercise,
        @JsonDeserialize(using = StrictLong.class) Long analysisId,
        @JsonDeserialize(using = StrictString.class) String message) {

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
        String text = message == null || message.isBlank() ? null : message;
        if (text != null && (Texts.length(text) > 500 || Texts.hasNul(text))) {
            throw InvalidInput.field("message", "메시지는 500자 이하로 입력해 주세요.");
        }
        return new CreateCallRequest(mode, trainerId, exercise, analysisId, text);
    }
}
