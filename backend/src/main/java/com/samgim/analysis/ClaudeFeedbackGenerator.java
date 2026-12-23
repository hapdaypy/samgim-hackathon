package com.samgim.analysis;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class ClaudeFeedbackGenerator implements FeedbackGenerator, AutoCloseable {
    // 생각 과정의 토큰도 여기에 든다.
    private static final long MAX_TOKENS = 4000;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final OutputConfig OUTPUT_CONFIG = OutputConfig.builder()
            .effort(OutputConfig.Effort.LOW)
            .format(JsonOutputFormat.builder().schema(schema()).build())
            .build();

    private final AnthropicClient client;
    private final String model;

    ClaudeFeedbackGenerator(ClaudeProperties properties, Duration timeout) {
        model = properties.model();
        client = AnthropicOkHttpClient.builder()
                .apiKey(properties.apiKey())
                .baseUrl(properties.baseUrl())
                .maxRetries(0)
                .timeout(timeout)
                // ANTHROPIC_LOG=debug로 측정 결과와 답변이 로그에 남지 않게 한다.
                .logLevel(LogLevel.OFF)
                .build();
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public Reply generate(Input input) throws FeedbackFailure {
        Message message = client.messages().create(MessageCreateParams.builder()
                .model(model)
                .maxTokens(MAX_TOKENS)
                .system(INSTRUCTIONS)
                .outputConfig(OUTPUT_CONFIG)
                .addUserMessage(MAPPER.writeValueAsString(input))
                .build());
        long inputTokens = message.usage().inputTokens();
        long outputTokens = message.usage().outputTokens();
        var stopReason = message.stopReason().orElse(null);
        if (!StopReason.END_TURN.equals(stopReason)) {
            throw new FeedbackFailure("STOP_REASON_" + (stopReason == null ? "MISSING" : stopReason.asString().toUpperCase(Locale.ROOT)),
                    inputTokens, outputTokens);
        }
        String text = message.content().stream().flatMap(block -> block.text().stream())
                .map(block -> block.text()).collect(Collectors.joining());
        var output = parse(text);
        if (output == null) {
            throw new FeedbackFailure("FORMAT", inputTokens, outputTokens);
        }
        return new Reply(output, inputTokens, outputTokens);
    }

    @Override
    public void close() {
        client.close();
    }

    private static Output parse(String text) {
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
        return new Output(good.isNull() ? null : good.asString(), focusText.asString(), sentences,
                accessoryCode.isNull() ? null : accessoryCode.asString());
    }

    private static boolean isStringOrNull(JsonNode node) {
        return node != null && (node.isString() || node.isNull());
    }

    private static JsonOutputFormat.Schema schema() {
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
        return JsonOutputFormat.Schema.builder()
                .putAdditionalProperty("type", JsonValue.from("object"))
                .putAdditionalProperty("properties", JsonValue.from(properties))
                .putAdditionalProperty("required", JsonValue.from(List.copyOf(properties.keySet())))
                .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                .build();
    }
}
