package com.samgim.call;

import java.util.OptionalLong;

import tools.jackson.databind.JsonNode;

final class CallMessages {
    private CallMessages() {}

    /** callId가 JSON 정수가 아니면 비어 있다. */
    static OptionalLong callId(JsonNode data) {
        JsonNode value = data.path("callId");
        return value.isIntegralNumber() && value.canConvertToLong()
                ? OptionalLong.of(value.asLong())
                : OptionalLong.empty();
    }
}
