package com.samgim.chat;

import com.samgim.common.InvalidInput;
import com.samgim.common.StrictInteger;
import com.samgim.common.StrictLong;
import com.samgim.common.StrictString;
import tools.jackson.databind.annotation.JsonDeserialize;

record CreateThreadRequest(
        @JsonDeserialize(using = StrictLong.class) Long trainerId,
        @JsonDeserialize(using = StrictString.class) String clientMessageId,
        @JsonDeserialize(using = StrictString.class) String text,
        @JsonDeserialize(using = StrictLong.class) Long videoId,
        @JsonDeserialize(using = StrictLong.class) Long analysisId,
        SendMessageRequest.Target target,
        @JsonDeserialize(using = StrictInteger.class) Integer credits) {

    CreateThreadRequest validated() {
        if (trainerId == null) {
            throw InvalidInput.field("trainerId", "트레이너를 선택해 주세요.");
        }
        SendMessageRequest.requirePositive("trainerId", trainerId);
        if (credits == null || credits < 0) {
            throw InvalidInput.field("credits", "0 이상의 정수를 입력해 주세요.");
        }
        var message = message().validated();
        return new CreateThreadRequest(trainerId, message.clientMessageId(), message.text(), videoId, analysisId,
                target, credits);
    }

    SendMessageRequest message() {
        return new SendMessageRequest(clientMessageId, text, videoId, analysisId, target);
    }
}
