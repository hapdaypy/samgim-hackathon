package com.samgim.analysis;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiFeedbackGeneratorTest {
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
    private volatile String response = completed(ANSWER);
    private volatile boolean delayed;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/v1/responses", exchange -> {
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
        assertThat(request.propertyNames()).containsExactlyInAnyOrder("model", "store", "instructions", "input",
                "max_output_tokens", "reasoning", "text");
        assertThat(request.get("model").asString()).isEqualTo("gpt-6.3-astra");
        assertThat(request.get("store").asBoolean()).isFalse();
        assertThat(request.get("max_output_tokens").asInt()).isEqualTo(4000);
        assertThat(request.get("instructions").asString()).isEqualTo(resource("feedback-instructions.txt"));
        assertThat(request.get("reasoning").get("effort").asString()).isEqualTo("low");
        assertThat(request.get("text").get("format")).isEqualTo(MAPPER.readTree("""
                {"type":"json_schema","name":"feedback","strict":true,"schema":{"type":"object","properties":{
                  "good":{"anyOf":[{"type":"string"},{"type":"null"}]},
                  "focusText":{"type":"string"},
                  "tips":{"type":"array","items":{"type":"string"}},
                  "accessoryCode":{"anyOf":[{"type":"string","enum":["SUITCASE_CARRY","SIDE_PLANK","SPLIT_SQUAT",
                    "PAUSE_GOBLET_SQUAT","BAND_SIDE_WALK","STEP_UP","EMPTY_BAR_PAUSE_BENCH","DUMBBELL_BENCH"]},
                    {"type":"null"}]}},
                  "required":["good","focusText","tips","accessoryCode"],"additionalProperties":false}}
                """));
        // 필드 순서와 null까지 명세 예시와 같다.
        assertThat(request.get("input").asString())
                .isEqualTo(MAPPER.readTree(resource("feedback-input.json")).toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"max_output_tokens", "content_filter"})
    void failsUnlessTheResponseIsComplete(String reason) throws Exception {
        response = message("incomplete", reason, "output_text", ANSWER);
        assertFailure("STATUS_" + reason.toUpperCase());
    }

    @Test
    void failsOnARefusal() throws Exception {
        response = message("completed", null, "refusal", ANSWER);
        assertFailure("REFUSAL");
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
        response = completed(text);
        assertFailure("FORMAT");
    }

    @ParameterizedTest
    @CsvSource({"500, '{\"error\":{\"code\":null,\"message\":\"비밀\"}}', HTTP_500",
        "502, '<html>', HTTP_502",
        "401, '{\"error\":{\"code\":\"invalid_api_key\"}}', HTTP_401_INVALID_API_KEY",
        "429, '{\"error\":{\"code\":\"credit_balance_exhausted\"}}', HTTP_429_CREDIT_BALANCE_EXHAUSTED",
        "400, '{\"error\":{\"code\":\"본문이 섞인 값\"}}', HTTP_400"})
    void failsOnceWithTheErrorCodeOnly(int code, String body, String reason) throws Exception {
        status = code;
        response = body;
        try (var generator = generator(Duration.ofSeconds(5))) {
            var input = input();
            assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(FeedbackFailure.class).hasMessage(reason);
        }
        assertThat(requests).hasSize(1);
    }

    @Test
    void givesUpAtTheTimeLimitWithoutRetrying() throws Exception {
        delayed = true;
        try (var generator = generator(Duration.ofMillis(200))) {
            var input = input();
            assertThatThrownBy(() -> generator.generate(input)).isInstanceOf(HttpTimeoutException.class);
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
        runner.withPropertyValues("app.analysis.openai.api-key=").run(context -> {
            var generator = context.getBean(FeedbackGenerator.class);
            assertThat(generator).isInstanceOf(UnconfiguredFeedbackGenerator.class);
            assertThat(generator.model()).isNull();
        });
        runner.withPropertyValues("app.analysis.openai.api-key=" + KEY, "app.analysis.openai.model=")
                .run(context -> assertThat(context.getBean(FeedbackGenerator.class).model())
                        .isEqualTo("gpt-6.3-astra"));
        runner.withPropertyValues("app.analysis.openai.api-key=" + KEY, "app.analysis.openai.model=gpt-6.2-sol")
                .run(context -> assertThat(context.getBean(FeedbackGenerator.class).model())
                        .isEqualTo("gpt-6.2-sol"));
        runner.withPropertyValues("app.analysis.openai.api-key=" + KEY, "app.analysis.claude.api-key=" + KEY)
                .run(context -> assertThat(context.getBean(FeedbackGenerator.class))
                        .isInstanceOf(OpenAiFeedbackGenerator.class));
        assertThat(new OpenAiProperties(KEY, null, null).toString()).doesNotContain(KEY);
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

    private OpenAiFeedbackGenerator generator(Duration timeout) {
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        return new OpenAiFeedbackGenerator(new OpenAiProperties(KEY, null, url), timeout);
    }

    private static FeedbackGenerator.Input input() throws IOException {
        return MAPPER.readValue(resource("feedback-input.json"), FeedbackGenerator.Input.class);
    }

    private static String resource(String name) throws IOException {
        try (var stream = OpenAiFeedbackGeneratorTest.class.getResourceAsStream("/analysis/" + name)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String completed(String text) {
        return message("completed", null, "output_text", text);
    }

    private static String message(String status, String incompleteReason, String type, String text) {
        var message = MAPPER.createObjectNode().put("id", "resp_1").put("status", status);
        if (incompleteReason != null) {
            message.putObject("incomplete_details").put("reason", incompleteReason);
        }
        var output = message.putArray("output");
        output.addObject().put("type", "reasoning").putArray("summary");
        output.addObject().put("type", "message").put("role", "assistant").putArray("content")
                .addObject().put("type", type).put("refusal".equals(type) ? "refusal" : "text", text);
        message.putObject("usage").put("input_tokens", 11).put("output_tokens", 22);
        return message.toString();
    }
}
