package com.samgim.chat;

import com.samgim.common.InvalidInput;
import com.samgim.common.StrictLong;
import com.samgim.common.StrictString;
import tools.jackson.databind.annotation.JsonDeserialize;

record CreateThreadRequest(
        @JsonDeserialize(using = StrictLong.class) Long trainerId,
        @JsonDeserialize(using = StrictString.class) String clientMessageId,
        @JsonDeserialize(using = StrictString.class) String text,
        @JsonDeserialize(using = StrictLong.class) Long videoId,
        @JsonDeserialize(using = StrictLong.class) Long analysisId,
        SendMessageRequest.Target target) {

    CreateThreadRequest validated() {
        if (trainerId == null) {
            throw InvalidInput.field("trainerId", "트레이너를 선택해 주세요.");
        }
        SendMessageRequest.requirePositive("trainerId", trainerId);
        var message = message().validated();
        return new CreateThreadRequest(trainerId, message.clientMessageId(), message.text(), videoId, analysisId,
                target);
    }

    SendMessageRequest message() {
        return new SendMessageRequest(clientMessageId, text, videoId, analysisId, target);
    }
}
