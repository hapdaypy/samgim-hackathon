package com.samgim.analysis;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.samgim.common.Cursors;
import com.samgim.common.JwtTokenProvider;
import com.samgim.common.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AnalysisIntegrationTest.FeedbackTestConfiguration.class)
class AnalysisIntegrationTest {
    private static final String PREFIX = "/api/v1";
    private static final String ANALYSES = PREFIX + "/analyses";
    private static final String MEMBER = "member1@example.com";
    private static final String OTHER = "member2@example.com";
    private static final String TRAINER = "trainer1@example.com";
    private static final String JWT_SECRET = UUID.randomUUID().toString();
    private static final String TEMPLATE_SUMMARY = "골반 기울기와 골반 쏠림에서 오른쪽으로 약간 치우침이 보였어요.";
    private static final String TEMPLATE_TIP = "거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요.";

    // 캐시된 컨텍스트의 스케줄러가 계속 쓰므로 클래스가 끝나도 멈추지 않는다. 종료할 때 Testcontainers가 정리한다.
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_USERNAME", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
        registry.add("JWT_SECRET", () -> JWT_SECRET);
        registry.add("CORS_ALLOWED_ORIGIN", () -> "http://localhost:3000");
        registry.add("app.analysis.feedback-timeout", () -> "200ms");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtTokenProvider tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired ControlledFeedback generator;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM analysis_measurements");
        jdbc.update("DELETE FROM analyses");
        generator.calls.set(0);
        generator.lastInput.set(null);
        generator.behavior = input -> {
            throw new IllegalStateException("제공사 호출 실패");
        };
    }

    @Test
    void squatMatchesTheSpecAndReturnsCanonicalOrderForShuffledInput() throws Exception {
        var request = example("squat-request");
        var measurements = measurements(request);
        var first = measurements.remove(0);
        measurements.add(first);

        var actual = (ObjectNode) body(create(request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.source").value("TEMPLATE"))
                .andExpect(jsonPath("$.feedback.summary").value(TEMPLATE_SUMMARY))
                .andExpect(jsonPath("$.feedback.tips", contains(TEMPLATE_TIP))));
        assertThat(actual.get("id").asLong()).isPositive();
        assertThat(Instant.parse(actual.get("createdAt").asString()).getNano() % 1000).isZero();
        var expected = example("squat-response");
        for (String field : List.of("id", "createdAt", "feedback")) {
            actual.remove(field);
            expected.remove(field);
        }
        assertThat(actual).isEqualTo(expected);
        assertThat(generator.calls.get()).isEqualTo(1);
    }

    @Test
    void rejectsUnexpectedDuplicateAndMissingMeasurements() throws Exception {
        var extra = example("squat-request");
        var wrist = ((ObjectNode) measurements(extra).get(0)).deepCopy().put("metric", "WRIST_HEIGHT_DIFF");
        measurements(extra).add(wrist);
        invalid(create(extra)).andExpect(jsonPath("$.fieldErrors[0].field").value("measurements"));

        var missing = example("squat-request");
        measurements(missing).remove(1);
        invalid(create(missing))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("measurements"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("SQUAT에 필요한 PELVIS_TILT(BOTTOM)가 없습니다."));

        var duplicate = example("squat-request");
        measurements(duplicate).add(measurements(duplicate).get(0).deepCopy());
        invalid(create(duplicate)).andExpect(jsonPath("$.fieldErrors[0].field").value("measurements"));
    }

    @Test
    void rejectsDifferentRepCountsAndEmptyRepsButAcceptsOneRep() throws Exception {
        var different = example("squat-request");
        reps(different, 0).add(mapper.createObjectNode().put("timeMs", 12000).put("value", 0));
        invalid(create(different)).andExpect(jsonPath("$.fieldErrors[0].field").value("measurements"));

        var empty = example("squat-request");
        reps(empty, 0).removeAll();
        invalid(create(empty)).andExpect(jsonPath("$.fieldErrors[0].field").value("measurements[0].reps"));

        var one = example("squat-request");
        for (int i = 0; i < measurements(one).size(); i++) {
            while (reps(one, i).size() > 1) {
                reps(one, i).remove(1);
            }
        }
        create(one).andExpect(status().isCreated()).andExpect(jsonPath("$.repCount").value(1));
    }

    @Test
    void rejectsRepTimingMismatchesDuplicateAndDescendingTimes() throws Exception {
        for (int invalidTime : List.of(5201, 1800, 1799)) {
            var request = example("squat-request");
            rep(request, 1, 1).put("timeMs", invalidTime);
            invalid(create(request));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"deadlift-request", "bench-request"})
    void acceptsTwoPhaseExamplesAndRejectsWithinAndBetweenRepOverlap(String example) throws Exception {
        var request = example(example);
        String firstPhase = measurements(request).get(0).get("phase").asString();
        var expectedOrder = new ArrayList<String>();
        for (JsonNode item : measurements(request)) {
            expectedOrder.add(item.get("phase").asString() + ":" + item.get("metric").asString());
        }
        var reversed = mapper.createArrayNode();
        for (int index = measurements(request).size() - 1; index >= 0; index--) {
            reversed.add(measurements(request).get(index));
        }
        request.set("measurements", reversed);

        var created = body(create(request).andExpect(status().isCreated()));
        var actualOrder = new ArrayList<String>();
        for (JsonNode item : created.get("measurements")) {
            actualOrder.add(item.get("phase").asString() + ":" + item.get("metric").asString());
        }
        assertThat(actualOrder).containsExactlyElementsOf(expectedOrder);

        for (int firstPhaseRep : List.of(0, 1)) {
            var invalid = example(example);
            int overlappingTime = rep(invalid, 0, firstPhaseRep).get("timeMs").asInt();
            for (JsonNode item : measurements(invalid)) {
                if (!item.get("phase").asString().equals(firstPhase)) {
                    ((ObjectNode) item.get("reps").get(0)).put("timeMs", overlappingTime);
                }
            }
            invalid(create(invalid)).andExpect(jsonPath("$.fieldErrors[0].field").value("measurements"));
        }
    }

    @Test
    void rejectsMissingFieldsAndInvalidAnalyzerVersion() throws Exception {
        for (String field : List.of("exercise", "measurements", "analyzerVersion")) {
            var request = example("squat-request");
            request.remove(field);
            invalid(create(request)).andExpect(jsonPath("$.fieldErrors[0].field").value(field));
        }
        for (String version : List.of("", "1_0", "a".repeat(21))) {
            invalid(create(example("squat-request").put("analyzerVersion", version)))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("analyzerVersion"));
        }
        invalid(create(example("squat-request").put("analyzerVersion", 1)))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("analyzerVersion"));
    }

    @Test
    void rejectsCoercedNumbersAndNonIntegralRepTimes() throws Exception {
        var request = example("squat-request");
        rep(request, 0, 0).put("value", "5");
        invalid(create(request));
        request = example("squat-request");
        rep(request, 0, 0).put("timeMs", "1800");
        invalid(create(request));
        request = example("squat-request");
        rep(request, 0, 0).put("timeMs", 1800.5);
        invalid(create(request));
        request = example("squat-request");
        ((ObjectNode) request.get("pain")).put("level", "4");
        invalid(create(request));
        request = example("squat-request");
        ((ObjectNode) request.get("pain")).put("level", 4.5);
        invalid(create(request));
    }

    @Test
    void validatesOriginalValueBeforeRoundingAndKeepsExactJsonDecimals() throws Exception {
        String request = example("squat-request").toString();
        invalid(perform(post(ANALYSES).contentType(MediaType.APPLICATION_JSON)
                .content(request.replace("\"value\":1.1", "\"value\":90.000000000000000000001")), MEMBER, Role.MEMBER))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("measurements[0].reps[0].value"));

        var rounded = example("squat-request");
        for (int index = 0; index < 3; index++) {
            rep(rounded, 0, index).put("value", new BigDecimal("4.995"));
        }
        long id = body(create(rounded).andExpect(status().isCreated())
                .andExpect(jsonPath("$.measurements[0].level").value("SLIGHT"))).get("id").asLong();
        assertThat(jdbc.queryForObject("""
                SELECT rep_values -> 0 ->> 'value' FROM analysis_measurements
                WHERE analysis_id = ? AND metric = 'SHOULDER_TILT'
                """, String.class, id)).isEqualTo("5.00");
    }

    @Test
    void acceptsMissingOrNullPainAndRejectsInvalidPain() throws Exception {
        var request = example("squat-request");
        request.remove("pain");
        create(request).andExpect(status().isCreated()).andExpect(jsonPath("$.pain").value(nullValue()));
        create(request.putNull("pain")).andExpect(status().isCreated()).andExpect(jsonPath("$.pain").value(nullValue()));

        for (int level : List.of(0, 11)) {
            var invalid = example("squat-request");
            ((ObjectNode) invalid.get("pain")).put("level", level);
            invalid(create(invalid)).andExpect(jsonPath("$.fieldErrors[0].field").value("pain.level"));
        }
        for (String field : List.of("part", "level", "timing")) {
            var invalid = example("squat-request");
            ((ObjectNode) invalid.get("pain")).remove(field);
            invalid(create(invalid)).andExpect(jsonPath("$.fieldErrors[0].field").value("pain." + field));
        }
    }

    @Test
    void fallsBackIfFeedbackTimesOutAndInterruptsTheCall() throws Exception {
        var interrupted = new CountDownLatch(1);
        generator.behavior = input -> {
            try {
                new CountDownLatch(1).await();
                throw new AssertionError("호출이 시간 제한 없이 끝났습니다.");
            } catch (InterruptedException exception) {
                interrupted.countDown();
                throw exception;
            }
        };
        create(example("squat-request")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.source").value("TEMPLATE"));
        assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(generator.calls.get()).isEqualTo(1);
    }

    @Test
    void fallsBackForEveryInvalidFeedbackShape() throws Exception {
        List<FeedbackGenerator.Output> invalid = List.of(
                new FeedbackGenerator.Output(" ", List.of("팁")),
                new FeedbackGenerator.Output("가".repeat(201), List.of("팁")),
                new FeedbackGenerator.Output("요약", List.of()),
                new FeedbackGenerator.Output("요약", List.of("1", "2", "3", "4")),
                new FeedbackGenerator.Output("요약", List.of(" ")),
                new FeedbackGenerator.Output("요약", List.of("가".repeat(201))));
        for (var output : invalid) {
            generator.behavior = input -> output;
            create(example("squat-request")).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.feedback.source").value("TEMPLATE"));
        }
        assertThat(generator.calls.get()).isEqualTo(invalid.size());
    }

    @Test
    void balancedResultsDoNotCallFeedbackGenerator() throws Exception {
        var bench = example("bench-request");
        for (int measurement = 0; measurement < measurements(bench).size(); measurement++) {
            for (int rep = 0; rep < 3; rep++) {
                rep(bench, measurement, rep).put("value", 0);
            }
        }
        create(bench).andExpect(status().isCreated())
                .andExpect(jsonPath("$.overallLevel").value("BALANCED"))
                .andExpect(jsonPath("$.feedback.source").value("TEMPLATE"))
                .andExpect(jsonPath("$.feedback.summary").value("일정한 불균형은 보이지 않았어요."));
        assertThat(generator.calls.get()).isZero();
        member(get(ANALYSES)).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].issues").isEmpty());
    }

    @Test
    void sendsOnlyTheExerciseRepCountAndUnbalancedResultsToTheGenerator() throws Exception {
        generator.behavior = input -> new FeedbackGenerator.Output("치우침이 보였어요.", List.of("자세를 확인해 보세요."));
        create(example("squat-request")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.feedback.source").value("LLM"))
                .andExpect(jsonPath("$.feedback.summary").value("치우침이 보였어요."))
                .andExpect(jsonPath("$.feedback.tips", contains("자세를 확인해 보세요.")));
        assertThat(generator.calls.get()).isEqualTo(1);
        var input = mapper.readTree(mapper.writeValueAsBytes(generator.lastInput.get()));
        assertThat(input).isEqualTo(mapper.readTree("""
                {
                  "exercise":"SQUAT","repCount":3,"issues":[
                    {"metric":"PELVIS_TILT","phase":"BOTTOM","value":7.2,"unit":"DEGREE",
                     "direction":"RIGHT","affectedReps":3,"level":"SLIGHT"},
                    {"metric":"PELVIS_SHIFT","phase":"BOTTOM","value":13.5,"unit":"PERCENT",
                     "direction":"RIGHT","affectedReps":2,"level":"SLIGHT"}
                  ]
                }
                """));
    }

    @Test
    void detailMatchesCreationIncludingAnEvenMedianAndTieTime() throws Exception {
        var request = example("squat-request");
        reps(request, 0).set(0, mapper.createObjectNode().put("timeMs", 1800).put("value", new BigDecimal("4.99")));
        rep(request, 0, 1).put("value", new BigDecimal("4.99"));
        rep(request, 0, 2).put("value", new BigDecimal("5.00"));
        for (int index = 0; index < measurements(request).size(); index++) {
            reps(request, index).add(mapper.createObjectNode().put("timeMs", 12000).put("value", 5));
        }
        var created = body(create(request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.measurements[0].value").value(5.0))
                .andExpect(jsonPath("$.measurements[0].level").value("BALANCED"))
                .andExpect(jsonPath("$.measurements[0].timeMs").value(1800)));
        long id = created.get("id").asLong();
        assertThat(jdbc.queryForObject("""
                SELECT median_value FROM analysis_measurements WHERE analysis_id = ? AND metric = 'SHOULDER_TILT'
                """, BigDecimal.class, id)).isEqualTo(new BigDecimal("4.995"));
        assertThat(body(member(get(ANALYSES + "/{id}", id)).andExpect(status().isOk()))).isEqualTo(created);
    }

    @Test
    void restrictsReadsToTheOwnerAndSubmissionAndListingToMembers() throws Exception {
        long id = createId("squat-request", MEMBER);
        perform(get(ANALYSES + "/{id}", id), OTHER, Role.MEMBER)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        perform(get(ANALYSES + "/{id}", id), TRAINER, Role.TRAINER)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        perform(submission(example("squat-request")), TRAINER, Role.TRAINER)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        perform(get(ANALYSES), TRAINER, Role.TRAINER)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(ANALYSES).contextPath(PREFIX)).andExpect(status().isUnauthorized());
        invalid(member(get(ANALYSES + "/abc")));
    }

    @Test
    void filtersByKoreanDateAndExerciseWithIssuesInCanonicalOrder() throws Exception {
        long earliest = createId("squat-request", MEMBER);
        long latest = createId("bench-request", MEMBER);
        setCreatedAt(earliest, "2026-11-30T15:00:00Z");
        setCreatedAt(latest, "2026-12-31T14:59:59.999999Z");
        setCreatedAt(createId("squat-request", MEMBER), "2026-11-30T14:59:59.999999Z");
        setCreatedAt(createId("squat-request", MEMBER), "2026-12-31T15:00:00Z");
        setCreatedAt(createId("squat-request", OTHER), "2026-12-23T00:00:00Z");

        member(decemberQuery()).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", contains((int) latest, (int) earliest)))
                .andExpect(jsonPath("$.items[0].issues[*].metric", contains("WRIST_HEIGHT_DIFF", "ELBOW_ANGLE_DIFF")))
                .andExpect(jsonPath("$.items[1].issues[*].metric", contains("PELVIS_TILT", "PELVIS_SHIFT")))
                .andExpect(jsonPath("$.items[1].issues[*].phase", contains("BOTTOM", "BOTTOM")))
                .andExpect(jsonPath("$.items[1].issues[*].level", contains("SLIGHT", "SLIGHT")))
                .andExpect(jsonPath("$.items[1].issues[*].direction", contains("RIGHT", "RIGHT")));

        member(decemberQuery().param("exercise", "SQUAT")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", contains((int) earliest)));
    }

    @Test
    void paginatesByDescendingTimestampAndIdAcrossATie() throws Exception {
        long oldest = createId("deadlift-request", MEMBER);
        long firstTie = createId("squat-request", MEMBER);
        long secondTie = createId("bench-request", MEMBER);
        long newest = createId("squat-request", MEMBER);
        setCreatedAt(oldest, "2026-12-15T01:00:00Z");
        setCreatedAt(firstTie, "2026-12-15T01:00:00.000001Z");
        setCreatedAt(secondTie, "2026-12-15T01:00:00.000001Z");
        setCreatedAt(newest, "2026-12-15T01:00:00.000002Z");

        var first = body(member(decemberQuery().param("size", "2")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", contains((int) newest, (int) secondTie))));
        String cursor = first.get("nextCursor").asString();
        assertThat(cursor).isEqualTo(Cursors.encode("2026-12-15T01:00:00.000001Z," + secondTie));
        member(decemberQuery().param("size", "2").param("cursor", cursor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", contains((int) firstTie, (int) oldest)))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-10-01, 2027-01-01",
        "2026-12-31, 2026-12-01",
        "2026-2-01, 2026-02-12",
        "2026-02-30, 2026-03-02",
        "2026/12/01, 2026-12-31"
    })
    void rejectsInvalidDateRanges(String from, String to) throws Exception {
        invalid(member(get(ANALYSES).param("from", from).param("to", to)));
    }

    @Test
    void requiresBothDatesAndAcceptsExactly92Days() throws Exception {
        invalid(member(get(ANALYSES).param("from", "2026-12-01")));
        invalid(member(get(ANALYSES).param("to", "2026-12-31")));
        member(get(ANALYSES).param("from", "2026-10-01").param("to", "2026-12-31"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void rejectsInvalidExerciseSizeAndCursor() throws Exception {
        invalid(member(get(ANALYSES).param("exercise", "RUN")));
        invalid(member(get(ANALYSES).param("size", "51")));
        for (String cursor : List.of("!", "", Cursors.encode("date,1"),
                Cursors.encode("2026-12-15T01:00:00Z,0"), Cursors.encode("2026-12-15T01:00:00.000000001Z,1"))) {
            invalid(member(get(ANALYSES).param("cursor", cursor)));
        }
    }

    private ObjectNode example(String name) throws Exception {
        try (var resource = getClass().getResourceAsStream("/analysis/" + name + ".json")) {
            return (ObjectNode) mapper.readTree(resource);
        }
    }

    private ArrayNode measurements(ObjectNode request) {
        return (ArrayNode) request.get("measurements");
    }

    private ArrayNode reps(ObjectNode request, int measurement) {
        return (ArrayNode) measurements(request).get(measurement).get("reps");
    }

    private ObjectNode rep(ObjectNode request, int measurement, int rep) {
        return (ObjectNode) reps(request, measurement).get(rep);
    }

    private MockHttpServletRequestBuilder submission(ObjectNode request) {
        return post(ANALYSES).contentType(MediaType.APPLICATION_JSON).content(request.toString());
    }

    private ResultActions create(ObjectNode request) throws Exception {
        return member(submission(request));
    }

    private long createId(String example, String email) throws Exception {
        var response = perform(submission(example(example)), email, Role.MEMBER).andExpect(status().isCreated());
        return body(response).get("id").asLong();
    }

    private ResultActions member(MockHttpServletRequestBuilder request) throws Exception {
        return perform(request, MEMBER, Role.MEMBER);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String email, Role role) throws Exception {
        long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        return mvc.perform(request.contextPath(PREFIX)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issue(id, role).accessToken()));
    }

    private JsonNode body(ResultActions response) throws Exception {
        return mapper.readTree(response.andReturn().getResponse().getContentAsByteArray());
    }

    private ResultActions invalid(ResultActions response) throws Exception {
        return response.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private MockHttpServletRequestBuilder decemberQuery() {
        return get(ANALYSES).param("from", "2026-12-01").param("to", "2026-12-31");
    }

    private void setCreatedAt(long id, String value) {
        var time = OffsetDateTime.ofInstant(Instant.parse(value), ZoneOffset.UTC);
        jdbc.update("UPDATE analyses SET created_at = ? WHERE id = ?", time, id);
    }

    @TestConfiguration
    static class FeedbackTestConfiguration {
        @Bean
        ControlledFeedback feedbackGenerator() {
            return new ControlledFeedback();
        }
    }

    static class ControlledFeedback implements FeedbackGenerator {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<Input> lastInput = new AtomicReference<>();
        volatile FeedbackGenerator behavior;

        @Override
        public Output generate(Input input) throws Exception {
            calls.incrementAndGet();
            lastInput.set(input);
            return behavior.generate(input);
        }
    }
}
