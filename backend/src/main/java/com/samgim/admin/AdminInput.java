package com.samgim.admin;

import com.samgim.common.InvalidInput;
import com.samgim.common.Texts;
import tools.jackson.databind.JsonNode;

/** 필드가 없는 것과 null을 구분해야 해서 본문을 JsonNode로 읽는다. */
final class AdminInput {
    private static final int MAX_REASON = 500;

    private AdminInput() {}

    static String reason(JsonNode body) {
        JsonNode node = body.path("reason");
        String reason = node.isString() ? node.asString().strip() : "";
        if (reason.isEmpty() || Texts.length(reason) > MAX_REASON || Texts.hasNul(reason)) {
            throw InvalidInput.field("reason", "사유는 1자 이상 500자 이하여야 합니다.");
        }
        return reason;
    }

    /** 필드는 반드시 있어야 하고, null은 직접 풀 때까지를 뜻한다. */
    static Integer days(JsonNode body) {
        if (body.has("days")) {
            JsonNode node = body.get("days");
            if (node.isNull()) {
                return null;
            }
            if (node.isInt() && (node.asInt() == 7 || node.asInt() == 30)) {
                return node.asInt();
            }
        }
        throw InvalidInput.field("days", "기간은 7, 30, null 중 하나여야 합니다.");
    }

    static <E extends Enum<E>> E choice(JsonNode body, String field, Class<E> type) {
        JsonNode node = body.path(field);
        if (node.isString()) {
            for (E value : type.getEnumConstants()) {
                if (value.name().equals(node.asString())) {
                    return value;
                }
            }
        }
        throw InvalidInput.field(field, "값이 올바르지 않습니다.");
    }
}
