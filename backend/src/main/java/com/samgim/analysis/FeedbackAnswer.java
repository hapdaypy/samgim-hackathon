package com.samgim.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** LLM 답변의 JSON 형식. 제공사가 달라도 같다. */
final class FeedbackAnswer {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private FeedbackAnswer() {}

    static Map<String, Object> schema() {
        var text = Map.of("type", "string");
        var nothing = Map.of("type", "null");
        // enum은 후보가 아니라 전체 목록이다. 스키마가 요청마다 바뀌면 API가 다시 준비해야 한다.
        var code = Map.of("type", "string",
                "enum", Arrays.stream(AccessoryExercise.values()).map(Enum::name).toList());
        var properties = new LinkedHashMap<String, Object>();
        properties.put("good", Map.of("anyOf", List.of(text, nothing)));
        properties.put("focusText", text);
        properties.put("tips", Map.of("type", "array", "items", text));
        properties.put("accessoryCode", Map.of("anyOf", List.of(code, nothing)));
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.copyOf(properties.keySet()));
        schema.put("additionalProperties", false);
        return schema;
    }

    /** 형식이 다르면 null. */
    static FeedbackGenerator.Output parse(String text) {
        JsonNode answer;
        try {
            answer = MAPPER.readTree(text);
        } catch (JacksonException exception) {
            return null;
        }
        JsonNode good = answer.get("good");
        JsonNode focusText = answer.get("focusText");
        JsonNode tips = answer.get("tips");
        JsonNode accessoryCode = answer.get("accessoryCode");
        if (!isStringOrNull(good) || focusText == null || !focusText.isString()
                || tips == null || !tips.isArray() || !isStringOrNull(accessoryCode)) {
            return null;
        }
        List<String> sentences = new ArrayList<>();
        for (JsonNode tip : tips) {
            if (!tip.isString()) {
                return null;
            }
            sentences.add(tip.asString());
        }
        return new FeedbackGenerator.Output(good.isNull() ? null : good.asString(), focusText.asString(), sentences,
                accessoryCode.isNull() ? null : accessoryCode.asString());
    }

    private static boolean isStringOrNull(JsonNode node) {
        return node != null && (node.isString() || node.isNull());
    }
}
