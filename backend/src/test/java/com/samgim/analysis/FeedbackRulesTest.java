package com.samgim.analysis;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.samgim.analysis.FeedbackFixtures.RULES;
import static com.samgim.analysis.FeedbackFixtures.squat;
import static com.samgim.analysis.Metric.*;
import static org.assertj.core.api.Assertions.assertThat;

class FeedbackRulesTest {
    @Test
    void putsNotableFirstThenTheLargerRatioThenTheProtocolOrder() {
        var slightLarge = squat(SHOULDER_TILT, "9.9");
        var notable = squat(PELVIS_TILT, "10");
        var balanced = squat(KNEE_INWARD_DIFF, "4.99");
        assertThat(RULES.priority(List.of(slightLarge, notable, balanced))).containsExactly(notable, slightLarge);

        // 13.5% / 20 = 0.675 < 7.2° / 10 = 0.72
        var tilt = squat(PELVIS_TILT, "7.2");
        var shift = squat(PELVIS_SHIFT, "13.5");
        assertThat(RULES.priority(List.of(shift, tilt))).containsExactly(tilt, shift);
        var biggerShift = squat(PELVIS_SHIFT, "-14.5");
        assertThat(RULES.priority(List.of(tilt, biggerShift))).containsExactly(biggerShift, tilt);

        var tiedShift = squat(PELVIS_SHIFT, "14");
        var tiedTilt = squat(PELVIS_TILT, "-7");
        assertThat(RULES.priority(List.of(tiedTilt, tiedShift))).containsExactly(tiedTilt, tiedShift);
        assertThat(RULES.priority(List.of(tiedShift, tiedTilt))).containsExactly(tiedShift, tiedTilt);
    }

    @ParameterizedTest
    @CsvSource({
        "PELVIS_TILT, 4.99 -4.99 0, true, false",
        "PELVIS_TILT, 0 0 5, false, true",
        "PELVIS_TILT, -5 0 0, false, true",
        "PELVIS_SHIFT, 9.99 -9.99, true, false",
        "PELVIS_SHIFT, 0 10 0, false, true",
        "PELVIS_TILT, -15 -15 15 15, false, true",
        "PELVIS_TILT, 7 7 7, false, false"
    })
    void isSteadyOnlyWhenEveryRepIsBelowTheThreshold(Metric metric, String values, boolean steady, boolean unsteady) {
        var reading = squat(metric, values.split(" "));
        assertThat(RULES.steady(reading)).isEqualTo(steady);
        assertThat(RULES.unsteady(reading)).isEqualTo(unsteady);
    }

    @ParameterizedTest
    @CsvSource({
        "PELVIS_TILT, 6 6 9 9, INCREASING",
        "PELVIS_TILT, 6 6 9 8.99, STEADY",
        "PELVIS_TILT, 9 9 6 6, DECREASING",
        "PELVIS_TILT, 9 8.99 6 6, STEADY",
        "PELVIS_TILT, -6 -6 -9 -9, INCREASING",
        "PELVIS_TILT, -9 -9 -6 -6, DECREASING",
        "PELVIS_SHIFT, 11 11 17 17, INCREASING",
        "PELVIS_SHIFT, 11 11 17 16.99, STEADY",
        "PELVIS_SHIFT, -17 -17 -11 -11, DECREASING",
        "PELVIS_TILT, 6 6 7 9 9, INCREASING",
        "PELVIS_TILT, -4.99 8 12 12 12, INCREASING"
    })
    void comparesTheFirstTwoAndLastTwoRepsFromFourReps(Metric metric, String values, FeedbackGenerator.Trend trend) {
        assertThat(RULES.trend(squat(metric, values.split(" ")))).isEqualTo(trend);
    }

    @ParameterizedTest
    @CsvSource({
        "6 9 9",
        "-5 8 12 12 12",
        "0 1 2 3"
    })
    void hasNoTrendForThreeRepsAnOppositeRepOrABalancedItem(String values) {
        assertThat(RULES.trend(squat(PELVIS_TILT, values.split(" ")))).isNull();
    }

    @ParameterizedTest
    @CsvSource(value = {"62, null", "62 52, VARIED", "62 53, STEADY", "50 62 52, VARIED", "60 60, STEADY"},
            nullValues = "null")
    void callsDepthVariedFromADifferenceOfTen(String depths, FeedbackGenerator.DepthConsistency expected) {
        assertThat(RULES.depthConsistency(Arrays.stream(depths.split(" ")).map(Integer::valueOf).toList()))
                .isEqualTo(expected);
    }

    @Test
    void hasNoDepthConsistencyWithoutDepths() {
        assertThat(RULES.depthConsistency(null)).isNull();
    }
}
