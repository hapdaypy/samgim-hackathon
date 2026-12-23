package com.samgim.analysis;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.InternalServerException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaudeFeedbackGeneratorTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String KEY = "test-key";
    private static final String ANSWER = """
            {"good":null,"focusText":"설명","tips":["팁"],"accessoryCode":"SPLIT_SQUAT"}""";

    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private final List<String> keys = new ArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String response = message("end_turn", ANSWER);
    private volatile boolean delayed;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/v1/messages", exchange -> {
            keys.add(exchange.getRequestHeaders().getFirst("Authorization"));
            requests.add(MAPPER.readTree(exchange.getRequestBody().readAllBytes()));
            if (delayed) {
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("content-type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
        executor.shutdownNow();
    }

    @Test
    void sendsTheModelLimitsEffortSchemaAndInputWithoutTemperature() throws Exception {
        var input = input();
        try (var generator = generator(Duration.ofSeconds(5))) {
            assertThat(generator.generate(input)).isEqualTo(new FeedbackGenerator.Reply(
                    new FeedbackGenerator.Output(null, "설명", List.of("팁"), "SPLIT_SQUAT"), 11, 22));
        }

        assertThat(keys).containsExactly("Bearer " + KEY);
        var request = requests.getFirst();
        assertThat(request.propertyNames())
                .containsExactlyInAnyOrder("model", "max_tokens", "system", "messages", "output_config");
        assertThat(request.get("model").asString()).isEqualTo("claude-opus-5-6");
        assertThat(request.get("max_tokens").asInt()).isEqualTo(4000);
        assertThat(request.get("system").asString()).isEqualTo(resource("feedback-instructions.txt"));
        assertThat(request.get("output_config").get("effort").asString()).isEqualTo("low");
        assertThat(request.get("output_config").get("format")).isEqualTo(MAPPER.readTree("""
                {"type":"json_schema","schema":{"type":"object","properties":{
                  "good":{"anyOf":[{"type":"string"},{"type":"null"}]},
                  "focusText":{"type":"string"},
                  "tips":{"type":"array","items":{"type":"string"}},
                  "accessoryCode":{"anyOf":[{"type":"string","enum":["SUITCASE_CARRY","SIDE_PLANK","SPLIT_SQUAT",
                    "PAUSE_GOBLET_SQUAT","BAND_SIDE_WALK","STEP_UP","EMPTY_BAR_PAUSE_BENCH","DUMBBELL_BENCH"]},
                    {"type":"null"}]}},
                  "required":["good","focusText","tips","accessoryCode"],"additionalProperties":false}}
                """));
        assertThat(request.get("messages")).hasSize(1);
        assertThat(request.get("messages").get(0).get("role").asString()).isEqualTo("user");
        // 필드 순서와 null까지 명세 예시와 같다.
        assertThat(request.get("messages").get(0).get("content").asString())
                .isEqualTo(MAPPER.readTree(resource("feedback-input.json")).toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"refusal", "max_tokens", "stop_sequence"})
    void failsUnlessTheTurnEndedNormally(String stopReason) throws Exception {
        response = message(stopReason, ANSWER);
        assertFailure("STOP_REASON_" + stopReason.toUpperCase());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "설명입니다",
        "",
        "[]",
        "{\"focusText\":\"설명\",\"tips\":[\"팁\"],\"accessoryCode\":null}",
        "{\"good\":null,\"focusText\":null,\"tips\":[\"팁\"],\"accessoryCode\":null}",
        "{\"good\":null,\"focusText\":\"설명\",\"tips\":\"팁\",\"accessoryCode\":null}",
        "{\"good\":null,\"focusText\":\"설명\",\"tips\":[1],\"accessoryCode\":null}",
        "{\"good\":1,\"focusText\":\"설명\",\"tips\":[\"팁\"],\"accessoryCode\":null}",
        "{\"good\":null,\"focusText\":\"설명\",\"tips\":[\"팁\"]}"
    })
    void failsOnAMalformedAnswer(String text) throws Exception {
        response = message("end_turn", text);
        assertFailure("FORMAT");
    }

    @Test
    void failsOnceWithoutRetryingOnAServerError() throws Exception {
        status = 500;
        response = "{\"type\":\"error\",\"error\":{\"type\":\"api_error\",\"message\":\"x\"}}";
        try (var generator = generator(Duration.ofSeconds(5))) {
            var input = input();
            assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(InternalServerException.class);
        }
        assertThat(requests).hasSize(1);
    }

    @Test
    void givesUpAtTheTimeLimitWithoutRetrying() throws Exception {
        delayed = true;
        try (var generator = generator(Duration.ofMillis(200))) {
            var input = input();
            assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(AnthropicException.class);
        }
        assertThat(requests).hasSize(1);
    }

    @Test
    void isUsedOnlyWhenAKeyIsSet() {
        var runner = new ApplicationContextRunner().withUserConfiguration(AnalysisConfiguration.class)
                .withPropertyValues("app.analysis.feedback-timeout=15s", "app.analysis.degree.slight=5",
                        "app.analysis.degree.notable=10", "app.analysis.percent.slight=10",
                        "app.analysis.percent.notable=20", "app.analysis.feedback.degree-change=3",
                        "app.analysis.feedback.percent-change=6", "app.analysis.feedback.depth-gap=10",
                        "app.analysis.feedback.compare-max-age=90d", "app.analysis.feedback.daily-limit=20",
                        "app.analysis.feedback.start-tilt-notice=5", "app.analysis.feedback.banned-words=진단");
        runner.withPropertyValues("app.analysis.claude.api-key=").run(context -> {
            var generator = context.getBean(FeedbackGenerator.class);
            assertThat(generator).isInstanceOf(UnconfiguredFeedbackGenerator.class);
            assertThat(generator.model()).isNull();
        });
        runner.withPropertyValues("app.analysis.claude.api-key=" + KEY, "app.analysis.claude.model=")
                .run(context -> assertThat(context.getBean(FeedbackGenerator.class).model())
                        .isEqualTo("claude-opus-5-6"));
        runner.withPropertyValues("app.analysis.claude.api-key=" + KEY, "app.analysis.claude.model=claude-haiku-5-5")
                .run(context -> assertThat(context.getBean(FeedbackGenerator.class).model())
                        .isEqualTo("claude-haiku-5-5"));
        assertThat(new ClaudeProperties(KEY, null, null).toString()).doesNotContain(KEY);
    }

    private void assertFailure(String reason) throws Exception {
        try (var generator = generator(Duration.ofSeconds(5))) {
            var input = input();
            assertThatThrownBy(() -> generator.generate(input)).isInstanceOfSatisfying(FeedbackFailure.class, failure -> {
                assertThat(failure).hasMessage(reason);
                assertThat(failure.inputTokens()).isEqualTo(11);
                assertThat(failure.outputTokens()).isEqualTo(22);
            });
        }
    }

    private ClaudeFeedbackGenerator generator(Duration timeout) {
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        return new ClaudeFeedbackGenerator(new ClaudeProperties(KEY, null, url), timeout);
    }

    private static FeedbackGenerator.Input input() throws IOException {
        return MAPPER.readValue(resource("feedback-input.json"), FeedbackGenerator.Input.class);
    }

    private static String resource(String name) throws IOException {
        try (var stream = ClaudeFeedbackGeneratorTest.class.getResourceAsStream("/analysis/" + name)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String message(String stopReason, String text) {
        var message = MAPPER.createObjectNode().put("id", "msg_1").put("type", "message").put("role", "assistant")
                .put("model", "claude-opus-5-6").put("stop_reason", stopReason).putNull("stop_sequence");
        var content = message.putArray("content");
        content.addObject().put("type", "thinking").put("thinking", "").put("signature", "s");
        content.addObject().put("type", "text").put("text", text);
        message.putObject("usage").put("input_tokens", 11).put("output_tokens", 22);
        return message.toString();
    }
}
