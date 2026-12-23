package com.samgim.analysis;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import com.samgim.support.ApiTestSupport;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(FeedbackIntegrationTest.Fakes.class)
@ExtendWith(OutputCaptureExtension.class)
// 연결을 세는 테스트에 스케줄러가 끼어들지 않게 한다.
@TestPropertySource(properties = {
    "app.analysis.feedback-timeout=1s", "app.call.sweep-interval=1h", "app.media.cleanup-interval=1h"})
class FeedbackIntegrationTest extends ApiTestSupport {
    private static final String ANALYSES = PREFIX + "/analyses";
    private static final String MEMBER = "member1@example.com";
    private static final String OTHER = "member2@example.com";
    private static final String TRAINER = "trainer1@example.com";

    @Autowired FakeGenerator generator;
    @Autowired DataSource dataSource;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM feedback_messages");
        jdbc.update("DELETE FROM feedback_threads");
        jdbc.update("DELETE FROM analysis_measurements");
        jdbc.update("DELETE FROM analyses");
        generator.calls.set(0);
        generator.lastInput.set(null);
        generator.behavior = input -> answer(null, "먼저 보면 좋아요.", null);
        generator.model = "test-model";
    }

    @Test
    void producesTheSpecExampleFromTheSpecRequest() throws Exception {
        var expected = (ObjectNode) resource("feedback-response");
        long previousId = previousExample();
        var expectedFeedback = (ObjectNode) expected.get("feedback");
        generator.behavior = input -> new FeedbackGenerator.Reply(new FeedbackGenerator.Output(
                expectedFeedback.get("good").asString(), expectedFeedback.get("focus").get("text").asString(),
                List.of(expectedFeedback.get("tips").get(0).asString(),
                        expectedFeedback.get("tips").get(1).asString()), "SPLIT_SQUAT"), 100, 50);

        var created = created(MEMBER, request());

        var comparison = (ObjectNode) expectedFeedback.get("comparison");
        comparison.put("analysisId", previousId).put("createdAt", created.get("feedback").get("comparison")
                .get("createdAt").asString());
        for (String field : List.of("analyzerVersion", "feedback", "notices", "depths")) {
            // put(long)과 읽은 정수는 노드 종류가 달라 다시 읽어 비교한다.
            assertThat(created.get(field)).as(field).isEqualTo(mapper.readTree(expected.get(field).toString()));
        }
        assertThat(created.get("startTilt").get("shoulder").decimalValue()).isEqualByComparingTo("-6.4");
        assertThat(created.get("startTilt").get("pelvis").decimalValue()).isEqualByComparingTo("1.2");
        assertThat(detail(MEMBER, created)).isEqualTo(created);
        assertThat(mapper.readTree(mapper.writeValueAsBytes(generator.lastInput.get())))
                .isEqualTo(resource("feedback-input"));
        assertThat(column(created, "feedback_model")).isEqualTo("test-model");
        assertThat(column(created, "feedback_prompt_version")).isEqualTo("1");
        assertThat(column(created, "feedback_detail ->> 'accessoryCode'")).isEqualTo("SPLIT_SQUAT");
    }

    @Test
    void keepsTheSummaryWhenTheModelIsNotUsed() throws Exception {
        generator.behavior = input -> {
            throw new IllegalStateException("호출 실패");
        };
        var created = created(MEMBER, request());

        assertThat(created.get("feedback").get("summary").asString())
                .isEqualTo(resource("feedback-response").get("feedback").get("summary").asString());
        assertTemplate(created, "가장 내려갔을 때 골반 오른쪽이 서 있을 때보다 약간 더 내려갔어요. 이 항목부터 확인해 보세요.",
                "거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요.");
        assertThat(detail(MEMBER, created)).isEqualTo(created);
        assertThat(column(created, "feedback_model")).isEqualTo("test-model");
        assertThat(column(created, "feedback_prompt_version")).isEqualTo("1");
    }

    @Test
    void usesTheTemplateWithoutCallingWhenThereIsNoKey() throws Exception {
        generator.model = null;
        var created = created(MEMBER, request());

        assertTemplate(created, "가장 내려갔을 때 골반 오른쪽이 서 있을 때보다 약간 더 내려갔어요. 이 항목부터 확인해 보세요.",
                "거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요.");
        assertNotCalled(created);
    }

    @Test
    void acceptsMissingOrNullStartTiltAndDepths() throws Exception {
        var missing = request();
        missing.remove("startTilt");
        missing.remove("depths");
        var explicit = request();
        explicit.putNull("startTilt").putNull("depths");
        for (var request : List.of(missing, explicit)) {
            var created = created(MEMBER, request);
            assertThat(created.get("startTilt").isNull()).isTrue();
            assertThat(created.get("depths").isNull()).isTrue();
            assertThat(created.get("notices")).isEmpty();
            assertThat(detail(MEMBER, created)).isEqualTo(created);
            assertThat(column(created, "depths IS NULL AND start_pelvis_tilt IS NULL")).isEqualTo("true");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"shoulder\":1}", "{\"pelvis\":1}", "{\"shoulder\":1,\"pelvis\":null}", "{\"shoulder\":\"1\",\"pelvis\":1}",
        "{\"shoulder\":90.001,\"pelvis\":1}", "{\"shoulder\":1,\"pelvis\":-90.001}",
        "{\"shoulder\":91,\"pelvis\":1}", "\"1\"", "[]"
    })
    void rejectsAnInvalidStartTilt(String startTilt) throws Exception {
        var request = request();
        request.set("startTilt", mapper.readTree(startTilt));
        assertError(submit(MEMBER, request), 400, "INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "[62,60]", "[62,60,48,1]", "[62,null,48]", "[62,60.5,48]", "[62,\"60\",48]", "[62,-1,48]", "[62,101,48]",
        "[]", "62"
    })
    void rejectsInvalidDepths(String depths) throws Exception {
        var request = request();
        request.set("depths", mapper.readTree(depths));
        assertError(submit(MEMBER, request), 400, "INVALID_INPUT");
    }

    @Test
    void acceptsTheBoundsAndRoundsTheStartTiltHalfUpBeforeTheNotice() throws Exception {
        var request = request();
        request.set("depths", mapper.readTree("[0,100,50]"));
        request.set("startTilt", mapper.readTree("{\"shoulder\":-90,\"pelvis\":90}"));
        submit(MEMBER, request).andExpect(status().isCreated());

        request.set("startTilt", mapper.readTree("{\"shoulder\":-4.995,\"pelvis\":1.004}"));
        var rounded = created(MEMBER, request);
        assertThat(rounded.get("startTilt").get("shoulder").decimalValue()).isEqualByComparingTo("-5.00");
        assertThat(rounded.get("startTilt").get("pelvis").decimalValue()).isEqualByComparingTo("1.00");
        assertThat(rounded.get("notices").get(0).get("code").asString()).isEqualTo("START_TILT");
        assertThat(detail(MEMBER, rounded)).isEqualTo(rounded);

        request.set("startTilt", mapper.readTree("{\"shoulder\":4.994,\"pelvis\":0}"));
        assertThat(created(MEMBER, request).get("notices")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"deadlift-request", "bench-request"})
    void acceptsTheNewFieldsOnlyForSquat(String name) throws Exception {
        var request = (ObjectNode) resource(name);
        request.set("startTilt", mapper.readTree("{\"shoulder\":1,\"pelvis\":1}"));
        assertError(submit(MEMBER, request), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("startTilt"));

        request.remove("startTilt");
        int reps = request.get("measurements").get(0).get("reps").size();
        ArrayNode depths = request.putArray("depths");
        for (int i = 0; i < reps; i++) {
            depths.add(50);
        }
        assertError(submit(MEMBER, request), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("depths"));

        request.putNull("startTilt").putNull("depths");
        submit(MEMBER, request).andExpect(status().isCreated());
    }

    @Test
    void doesNotChangeTheJudgementWithTheNewFields() throws Exception {
        var without = request();
        without.remove("startTilt");
        without.remove("depths");
        var first = created(MEMBER, without);
        var second = created(MEMBER, request());
        assertThat(second.get("measurements")).isEqualTo(first.get("measurements"));
        assertThat(second.get("overallLevel")).isEqualTo(first.get("overallLevel"));
    }

    @Test
    void stopsForSeverePainWithoutCallingTheModel() throws Exception {
        previousExample();
        var created = created(MEMBER, withPain(request(), 7));

        var feedback = created.get("feedback");
        for (String field : List.of("good", "focus", "comparison", "accessory")) {
            assertThat(feedback.get(field).isNull()).as(field).isTrue();
        }
        assertThat(feedback.get("tips").toString()).isEqualTo("[\"통증이 가라앉을 때까지 이 운동을 쉬어 주세요.\"]");
        assertThat(created.get("notices").get(0).get("code").asString()).isEqualTo("PAIN_STOP");
        assertThat(created.get("notices").get(1).get("code").asString()).isEqualTo("START_TILT");
        assertNotCalled(created);
        assertThat(detail(MEMBER, created)).isEqualTo(created);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 6})
    void usesAFixedSentenceForMildPain(int level) throws Exception {
        previousExample();
        var created = created(MEMBER, withPain(request(), level));

        assertTemplate(created, "가장 내려갔을 때 골반 오른쪽이 서 있을 때보다 약간 더 내려갔어요.",
                "아프지 않은 범위에서만 움직이고, 계속 아프면 운동을 멈추세요.");
        assertThat(created.get("feedback").get("comparison").get("text").asString())
                .isEqualTo("지난번보다 골반 쏠림이 줄었어요.");
        assertThat(created.get("notices")).extracting(node -> node.get("code").asString())
                .containsExactly("START_TILT");
        assertNotCalled(created);

        var balanced = created(MEMBER, withPain(balanced(3), level));
        assertThat(balanced.get("feedback").get("focus").isNull()).isTrue();
        assertThat(balanced.get("feedback").get("good").isNull()).isTrue();
        assertNotCalled(balanced);
    }

    @Test
    void praisesOnlySteadyResultsWhenAllAreBalanced() throws Exception {
        var steady = created(MEMBER, balanced(3));
        assertThat(steady.get("feedback").get("good").asString())
                .isEqualTo("측정한 항목이 모든 반복에서 균형 기준 안에 있었어요.");
        assertThat(steady.get("feedback").get("focus").isNull()).isTrue();
        assertThat(steady.get("feedback").get("tips").get(0).asString())
                .isEqualTo("같은 속도로 움직이며 좌우 균형을 확인해 보세요.");
        assertNotCalled(steady);

        var single = created(MEMBER, balanced(1));
        assertThat(single.get("feedback").get("good").asString())
                .isEqualTo("측정한 항목이 이번 동작에서 균형 기준 안에 있었어요.");
        assertThat(single.toString()).doesNotContain("모든 반복");

        var uneven = balanced(4);
        var reps = (ArrayNode) uneven.get("measurements").get(1).get("reps");
        List<Integer> values = List.of(-15, -15, 15, 15);
        for (int i = 0; i < values.size(); i++) {
            ((ObjectNode) reps.get(i)).put("value", values.get(i));
        }
        var mixed = created(MEMBER, uneven);
        assertThat(mixed.get("feedback").get("good").isNull()).isTrue();
        assertThat(mixed.get("feedback").get("comparison").isNull()).isTrue();
        assertNotCalled(mixed);
    }

    @Test
    void leavesUnsteadyItemsOutOfTheModelInput() throws Exception {
        var request = request();
        var reps = (ArrayNode) request.get("measurements").get(0).get("reps");
        ((ObjectNode) reps.get(0)).put("value", -15);
        ((ObjectNode) reps.get(2)).put("value", 15);
        created(MEMBER, request);

        var input = generator.lastInput.get();
        assertThat(input.issues()).extracting(FeedbackGenerator.Issue::name).doesNotContain("어깨 기울기");
        assertThat(input.steady()).extracting(FeedbackGenerator.Steady::name).containsExactly("좌우 무릎 모임 각도 차이");
    }

    @Test
    void neverSaysEveryRepForASingleRep() throws Exception {
        var request = request();
        for (JsonNode measurement : request.get("measurements")) {
            var reps = (ArrayNode) measurement.get("reps");
            reps.remove(2);
            reps.remove(1);
        }
        request.set("depths", mapper.readTree("[62]"));
        var created = created(MEMBER, request);

        assertThat(created.toString()).doesNotContain("모든 반복");
        assertThat(mapper.writeValueAsString(generator.lastInput.get())).doesNotContain("모든 반복");
        assertThat(generator.lastInput.get().depthConsistency()).isNull();
        assertThat(generator.lastInput.get().issues()).extracting(FeedbackGenerator.Issue::trend).containsOnlyNulls();
    }

    @Test
    void callsTheModelAtMostTwentyTimesInADayPerMember() throws Exception {
        generator.behavior = input -> answer(null, "왼쪽이 낮아요.", null);
        var first = created(MEMBER, request());
        assertThat(first.get("feedback").get("source").asString()).isEqualTo("TEMPLATE");
        for (int i = 1; i < 20; i++) {
            submit(MEMBER, request()).andExpect(status().isCreated());
        }
        assertThat(generator.calls.get()).isEqualTo(20);
        generator.behavior = input -> answer(null, "먼저 보면 좋아요.", null);

        var limited = created(MEMBER, request());
        assertThat(generator.calls.get()).isEqualTo(20);
        assertTemplate(limited, "가장 내려갔을 때 골반 오른쪽이 서 있을 때보다 약간 더 내려갔어요. 이 항목부터 확인해 보세요.",
                "거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요.");
        assertThat(column(limited, "feedback_model")).isNull();
        assertThat(column(limited, "feedback_prompt_version")).isNull();

        // 다른 회원의 호출은 세지 않는다.
        submit(OTHER, request()).andExpect(status().isCreated()).andExpect(jsonPath("$.feedback.source").value("LLM"));
        // 24시간이 지난 호출은 세지 않는다. 부르지 않은 기록(limited)은 원래 세지 않는다.
        setCreatedAt(first.get("id").asLong(), Instant.now().minus(25, ChronoUnit.HOURS));
        submit(MEMBER, request()).andExpect(status().isCreated()).andExpect(jsonPath("$.feedback.source").value("LLM"));
        assertThat(generator.calls.get()).isEqualTo(22);
    }

    @Test
    void fallsBackWhenTheModelIsSlowAndLogsNoContent(CapturedOutput output) throws Exception {
        generator.behavior = input -> {
            new CountDownLatch(1).await();
            return null;
        };
        submit(MEMBER, request()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.source").value("TEMPLATE"));
        generator.behavior = input -> answer(null, "오른쪽 비밀답변", null);
        submit(MEMBER, request()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.source").value("TEMPLATE"));
        generator.behavior = input -> {
            throw new IllegalStateException("비밀답변 13.5");
        };
        submit(MEMBER, request()).andExpect(status().isCreated());
        generator.behavior = input -> {
            throw new FeedbackFailure("STOP_REASON_REFUSAL", 7, 8);
        };
        submit(MEMBER, request()).andExpect(status().isCreated());

        var warnings = output.getOut().lines().filter(line -> line.contains("FeedbackService"))
                .map(line -> line.substring(line.indexOf("FeedbackService"))).collect(Collectors.joining("\n"));
        assertThat(warnings)
                .contains("reason=TIMEOUT", "reason=REJECTED", "reason=IllegalStateException",
                        "reason=STOP_REASON_REFUSAL, model=test-model", "inputTokens=7, outputTokens=8")
                .doesNotContain("13.5");
        assertThat(output.getAll()).doesNotContain("비밀답변");
    }

    @Test
    void holdsNoDatabaseConnectionWhileCallingTheModel() throws Exception {
        var active = new AtomicInteger(-1);
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        previousExample();
        generator.behavior = input -> {
            active.set(pool.getActiveConnections());
            return answer(null, "먼저 보면 좋아요.", null);
        };
        submit(MEMBER, request()).andExpect(status().isCreated());
        assertThat(active.get()).isZero();
    }

    @Test
    void comparesOnlyWithTheImmediatelyPreviousRecordOfTheSameMemberAndExercise() throws Exception {
        previousExample();
        var newer = previousExample();
        jdbc.update("UPDATE analyses SET analyzer_version = '1.0' WHERE id = ?", newer);
        assertThat(created(MEMBER, request()).get("feedback").get("comparison").isNull()).isTrue();

        reset();
        long old = previousExample();
        setCreatedAt(old, Instant.now().minus(91, ChronoUnit.DAYS));
        assertThat(created(MEMBER, request()).get("feedback").get("comparison").isNull()).isTrue();

        reset();
        long recent = previousExample();
        setCreatedAt(recent, Instant.now().minus(89, ChronoUnit.DAYS));
        submit(OTHER, request()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.comparison").doesNotExist());
        submit(MEMBER, (ObjectNode) resource("bench-request")).andExpect(status().isCreated());
        assertThat(created(MEMBER, request()).get("feedback").get("comparison").get("analysisId").asLong())
                .isEqualTo(recent);
    }

    @Test
    void keepsTheStoredComparisonAndHidesItFromTheTrainer() throws Exception {
        long previous = previousExample();
        var created = created(MEMBER, request());
        jdbc.update("UPDATE analysis_measurements SET median_value = 0, level = 'BALANCED' WHERE analysis_id = ?",
                previous);
        assertThat(detail(MEMBER, created)).isEqualTo(created);

        var share = mapper.createObjectNode().put("clientMessageId", UUID.randomUUID().toString())
                .put("text", "봐 주세요.").put("trainerId", userId(TRAINER))
                .put("analysisId", created.get("id").asLong());
        freePrices();
        as(MEMBER, json(post(PREFIX + "/feedback-threads"), withCredits(share).toString()))
                .andExpect(status().isCreated());
        var shown = (ObjectNode) detail(TRAINER, created);
        assertThat(shown.get("feedback").get("comparison").isNull()).isTrue();
        ((ObjectNode) shown.get("feedback")).set("comparison", created.get("feedback").get("comparison"));
        assertThat(shown).isEqualTo(created);
    }

    @Test
    void readsARecordFromBeforeThisFeatureAndListsItsVersion() throws Exception {
        long id = jdbc.queryForObject("""
                INSERT INTO analyses (user_id, exercise, rep_count, analyzer_version, overall_level, feedback_source,
                                      feedback_summary, feedback_tips, created_at)
                VALUES (?, 'BENCH_PRESS', 1, '1.0', 'SLIGHT', 'LLM', '예전 요약', '["1","2","3"]', now())
                RETURNING id
                """, Long.class, userId(MEMBER));
        jdbc.update("""
                INSERT INTO analysis_measurements (analysis_id, metric, phase, median_value, level, affected_reps,
                                                   time_ms, rep_values)
                VALUES (?, 'ELBOW_ANGLE_DIFF', 'BOTTOM', 6, 'SLIGHT', 1, 100, '[{"timeMs":100,"value":6.00}]')
                """, id);

        var found = body(as(MEMBER, get(ANALYSES + "/{id}", id)).andExpect(status().isOk()));
        var feedback = found.get("feedback");
        assertThat(feedback.get("summary").asString()).isEqualTo("예전 요약");
        assertThat(feedback.get("tips")).hasSize(3);
        for (String field : List.of("good", "focus", "comparison", "accessory")) {
            assertThat(feedback.get(field).isNull()).as(field).isTrue();
        }
        assertThat(found.get("startTilt").isNull()).isTrue();
        assertThat(found.get("depths").isNull()).isTrue();
        assertThat(found.get("measurements").get(0).get("metric").asString()).isEqualTo("ELBOW_ANGLE_DIFF");

        var item = body(as(MEMBER, get(ANALYSES)).andExpect(status().isOk())).get("items").get(0);
        assertThat(item.get("analyzerVersion").asString()).isEqualTo("1.0");
        assertThat(item.propertyNames()).containsExactlyInAnyOrder(
                "id", "exercise", "analyzerVersion", "repCount", "overallLevel", "issues", "pain", "createdAt");
    }

    @Test
    void requiresBothStartTiltColumnsOrNeither() throws Exception {
        long id = created(MEMBER, request()).get("id").asLong();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> jdbc.update("UPDATE analyses SET start_pelvis_tilt = NULL WHERE id = ?", id))
                .hasMessageContaining("analyses_start_tilt_check");
    }

    /** 명세 예시보다 골반이 더 쏠려 있던 지난 기록. */
    private long previousExample() throws Exception {
        var request = request();
        for (JsonNode rep : request.get("measurements").get(2).get("reps")) {
            ((ObjectNode) rep).put("value", new BigDecimal("19.9"));
        }
        long id = created(MEMBER, request).get("id").asLong();
        generator.calls.set(0);
        generator.lastInput.set(null);
        return id;
    }

    private static FeedbackGenerator.Reply answer(String good, String focusText, String accessory) {
        return new FeedbackGenerator.Reply(
                new FeedbackGenerator.Output(good, focusText, List.of("천천히 해 보세요."), accessory), 1, 1);
    }

    private ObjectNode request() throws Exception {
        return (ObjectNode) resource("feedback-request");
    }

    private ObjectNode balanced(int repCount) throws Exception {
        var request = request();
        request.remove("startTilt");
        request.remove("depths");
        for (JsonNode measurement : request.get("measurements")) {
            var reps = (ArrayNode) measurement.get("reps");
            reps.removeAll();
            for (int i = 0; i < repCount; i++) {
                reps.addObject().put("timeMs", 1000 * (i + 1)).put("value", 1);
            }
        }
        return request;
    }

    private static ObjectNode withPain(ObjectNode request, int level) {
        request.putObject("pain").put("part", "KNEE").put("level", level).put("timing", "DURING");
        return request;
    }

    private JsonNode resource(String name) throws Exception {
        try (var stream = getClass().getResourceAsStream("/analysis/" + name + ".json")) {
            return mapper.readTree(stream);
        }
    }

    private ResultActions submit(String email, ObjectNode request) throws Exception {
        return as(email, json(post(ANALYSES), request.toString()));
    }

    private JsonNode created(String email, ObjectNode request) throws Exception {
        return body(submit(email, request).andExpect(status().isCreated()));
    }

    private JsonNode detail(String email, JsonNode created) throws Exception {
        return body(as(email, get(ANALYSES + "/{id}", created.get("id").asLong())).andExpect(status().isOk()));
    }

    private String column(JsonNode analysis, String expression) {
        return jdbc.queryForObject("SELECT (" + expression + ")::text FROM analyses WHERE id = ?", String.class,
                analysis.get("id").asLong());
    }

    private void assertNotCalled(JsonNode analysis) {
        assertThat(generator.calls.get()).isZero();
        assertThat(analysis.get("feedback").get("source").asString()).isEqualTo("TEMPLATE");
        assertThat(column(analysis, "feedback_model")).isNull();
        assertThat(column(analysis, "feedback_prompt_version")).isNull();
    }

    private static void assertTemplate(JsonNode analysis, String focusText, String tip) {
        var feedback = analysis.get("feedback");
        assertThat(feedback.get("source").asString()).isEqualTo("TEMPLATE");
        assertThat(feedback.get("good").isNull()).isTrue();
        assertThat(feedback.get("accessory").isNull()).isTrue();
        assertThat(feedback.get("focus").get("text").asString()).isEqualTo(focusText);
        assertThat(feedback.get("tips").size()).isEqualTo(1);
        assertThat(feedback.get("tips").get(0).asString()).isEqualTo(tip);
    }

    private void setCreatedAt(long id, Instant time) {
        jdbc.update("UPDATE analyses SET created_at = ? WHERE id = ?",
                OffsetDateTime.ofInstant(time, ZoneOffset.UTC), id);
    }

    @TestConfiguration
    static class Fakes {
        @Bean
        FakeGenerator feedbackGenerator() {
            return new FakeGenerator();
        }
    }

    interface Behavior {
        FeedbackGenerator.Reply generate(FeedbackGenerator.Input input) throws Exception;
    }

    static class FakeGenerator implements FeedbackGenerator {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<Input> lastInput = new AtomicReference<>();
        volatile Behavior behavior;
        volatile String model;

        @Override
        public String model() {
            return model;
        }

        @Override
        public Reply generate(Input input) throws Exception {
            calls.incrementAndGet();
            lastInput.set(input);
            return behavior.generate(input);
        }
    }
}
