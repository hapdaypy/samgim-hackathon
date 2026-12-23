package com.samgim.analysis;

import java.time.Duration;
import java.util.Locale;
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
        var output = FeedbackAnswer.parse(text);
        if (output == null) {
            throw new FeedbackFailure("FORMAT", inputTokens, outputTokens);
        }
        return new Reply(output, inputTokens, outputTokens);
    }

    @Override
    public void close() {
        client.close();
    }

    private static JsonOutputFormat.Schema schema() {
        var schema = JsonOutputFormat.Schema.builder();
        FeedbackAnswer.schema().forEach((name, value) -> schema.putAdditionalProperty(name, JsonValue.from(value)));
        return schema.build();
    }
}
