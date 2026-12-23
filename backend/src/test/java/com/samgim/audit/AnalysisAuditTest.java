package com.samgim.audit;

import java.math.BigDecimal;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** docs/api/02-analysis.md */
class AnalysisAuditTest extends AuditSupport {
    @ParameterizedTest
    @CsvSource({
        "SQUAT, SHOULDER_TILT, 90", "SQUAT, PELVIS_TILT, 90", "SQUAT, PELVIS_SHIFT, 200",
        "SQUAT, KNEE_INWARD_DIFF, 90", "BENCH_PRESS, WRIST_HEIGHT_DIFF, 200"
    })
    void valueRangeIsInclusiveOnBothSides(String exercise, String metric, int limit) throws Exception {
        for (int sign : new int[] {1, -1}) {
            var inside = request(exercise, 1);
            set(inside, metric, BigDecimal.valueOf(sign * limit));
            create(inside).andExpect(status().isCreated());

            var outside = request(exercise, 1);
            set(outside, metric, BigDecimal.valueOf(sign * limit).add(new BigDecimal("0.001").multiply(
                    BigDecimal.valueOf(sign))));
            assertError(create(outside), 400, "INVALID_INPUT");
        }
    }

    @Test
    void acceptsThirtyRepsAndRejectsThirtyOne() throws Exception {
        create(request("SQUAT", 30)).andExpect(status().isCreated()).andExpect(jsonPath("$.repCount").value(30));
        assertError(create(request("SQUAT", 31)), 400, "INVALID_INPUT");
    }

    @ParameterizedTest
    @CsvSource({"0, 201", "30000, 201", "-1, 400", "30001, 400"})
    void repTimeBounds(int timeMs, int expected) throws Exception {
        var request = request("SQUAT", 1);
        for (var measurement : request.get("measurements")) {
            ((ObjectNode) measurement.get("reps").get(0)).put("timeMs", timeMs);
        }

        create(request).andExpect(status().is(expected));
    }

    @ParameterizedTest
    @CsvSource({"part, NECK", "timing, LATER", "part, knee"})
    void unknownPainValuesAreRejected(String field, String value) throws Exception {
        var request = request("SQUAT", 1);
        request.putObject("pain").put("part", "KNEE").put("level", 1).put("timing", "DURING").put(field, value);

        assertError(create(request), 400, "INVALID_INPUT");
    }

    @Test
    void painLevelOneAndTenAreAccepted() throws Exception {
        for (int level : new int[] {1, 10}) {
            var request = request("SQUAT", 1);
            request.putObject("pain").put("part", "ANKLE").put("level", level).put("timing", "NEXT_DAY");

            create(request).andExpect(status().isCreated()).andExpect(jsonPath("$.pain.level").value(level));
        }
    }

    @Test
    void detailOfAMissingAnalysisIs404AndAnonymousIs401() throws Exception {
        assertError(api(MEMBER, get(PREFIX + "/analyses/{id}", Long.MAX_VALUE)), 404, "NOT_FOUND");
        assertError(api(TRAINER, get(PREFIX + "/analyses/{id}", Long.MAX_VALUE)), 404, "NOT_FOUND");
        assertError(perform(get(PREFIX + "/analyses/{id}", 1)), 401, "UNAUTHORIZED");
    }

    private ResultActions create(ObjectNode request) throws Exception {
        return api(MEMBER, json(post(PREFIX + "/analyses"), request.toString()));
    }

    private ObjectNode request(String exercise, int reps) {
        var request = mapper.createObjectNode().put("exercise", exercise).put("analyzerVersion", "1.1");
        var measurements = request.putArray("measurements");
        if (exercise.equals("SQUAT")) {
            for (String metric : new String[] {"SHOULDER_TILT", "PELVIS_TILT", "PELVIS_SHIFT", "KNEE_INWARD_DIFF"}) {
                add(measurements, metric, "BOTTOM", reps, 0);
            }
        } else {
            add(measurements, "WRIST_HEIGHT_DIFF", "BOTTOM", reps, 0);
            add(measurements, "WRIST_HEIGHT_DIFF", "ASCENT_MID", reps, 100);
        }
        return request;
    }

    private void add(ArrayNode measurements, String metric, String phase, int reps, int offset) {
        var values = measurements.addObject().put("metric", metric).put("phase", phase).putArray("reps");
        IntStream.range(0, reps).forEach(i -> values.addObject().put("timeMs", i * 500 + offset).put("value", 0));
    }

    private void set(ObjectNode request, String metric, BigDecimal value) {
        for (var measurement : request.get("measurements")) {
            if (measurement.get("metric").asString().equals(metric)) {
                ((ObjectNode) measurement.get("reps").get(0)).put("value", value);
            }
        }
    }
}
