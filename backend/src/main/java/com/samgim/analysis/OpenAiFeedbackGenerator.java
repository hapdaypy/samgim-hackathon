package com.samgim.analysis;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** OpenAI Responses API. 응답 본문은 예외 메시지와 로그에 남기지 않는다. */
final class OpenAiFeedbackGenerator implements FeedbackGenerator, AutoCloseable {
    // 생각 과정의 토큰도 여기에 든다.
    private static final int MAX_TOKENS = 4000;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Map<String, Object> FORMAT = Map.of("format", Map.of(
            "type", "json_schema", "name", "feedback", "strict", true, "schema", FeedbackAnswer.schema()));

    private final HttpClient client;
    private final OpenAiProperties properties;
    private final Duration timeout;

    OpenAiFeedbackGenerator(OpenAiProperties properties, Duration timeout) {
        this.properties = properties;
        this.timeout = timeout;
        this.client = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public String model() {
        return properties.model();
    }

    @Override
    public Reply generate(Input input) throws FeedbackFailure, IOException, InterruptedException {
        // store를 끄지 않으면 OpenAI가 답변을 30일 동안 저장한다.
        var body = Map.of("model", properties.model(), "store", false, "instructions", INSTRUCTIONS,
                "input", MAPPER.writeValueAsString(input), "max_output_tokens", MAX_TOKENS,
                "reasoning", Map.of("effort", "low"), "text", FORMAT);
        var response = client.send(HttpRequest.newBuilder(URI.create(properties.baseUrl() + "/v1/responses"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + properties.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        var message = read(response.body());
        if (response.statusCode() != 200) {
            throw new FeedbackFailure("HTTP_" + response.statusCode() + errorCode(message), 0, 0);
        }
        long inputTokens = message.path("usage").path("input_tokens").asLong(0);
        long outputTokens = message.path("usage").path("output_tokens").asLong(0);
        if (!"completed".equals(message.path("status").asString(""))) {
            throw new FeedbackFailure("STATUS" + suffix(message.path("incomplete_details").path("reason")),
                    inputTokens, outputTokens);
        }
        var text = new StringBuilder();
        for (JsonNode item : message.path("output")) {
            for (JsonNode part : "message".equals(item.path("type").asString("")) ? item.path("content")
                    : MAPPER.createArrayNode()) {
                if ("refusal".equals(part.path("type").asString(""))) {
                    throw new FeedbackFailure("REFUSAL", inputTokens, outputTokens);
                }
                if ("output_text".equals(part.path("type").asString(""))) {
                    text.append(part.path("text").asString(""));
                }
            }
        }
        var output = FeedbackAnswer.parse(text.toString());
        if (output == null) {
            throw new FeedbackFailure("FORMAT", inputTokens, outputTokens);
        }
        return new Reply(output, inputTokens, outputTokens);
    }

    @Override
    public void close() {
        client.shutdownNow();
    }

    private static JsonNode read(String body) {
        try {
            return MAPPER.readTree(body);
        } catch (JacksonException exception) {
            return MAPPER.createObjectNode();
        }
    }

    /** 크레딧 부족과 잠깐의 제한이 모두 429라 코드를 함께 남긴다. */
    private static String errorCode(JsonNode message) {
        return suffix(message.path("error").path("code"));
    }

    private static String suffix(JsonNode code) {
        String value = code.asString("");
        return value.matches("[a-z0-9_]{1,50}") ? "_" + value.toUpperCase(Locale.ROOT) : "";
    }
}
