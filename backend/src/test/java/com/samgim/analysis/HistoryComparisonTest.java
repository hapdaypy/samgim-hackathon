package com.samgim.analysis;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.samgim.common.Exercise;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.samgim.analysis.FeedbackFixtures.FEEDBACK;
import static com.samgim.analysis.FeedbackFixtures.RULES;
import static com.samgim.analysis.FeedbackFixtures.reading;
import static com.samgim.analysis.FeedbackFixtures.squat;
import static com.samgim.analysis.Metric.*;
import static org.assertj.core.api.Assertions.assertThat;

class HistoryComparisonTest {
    private static final Instant NOW = Instant.parse("2026-12-23T05:00:00Z");
    private final HistoryComparison history = new HistoryComparison(RULES, FEEDBACK);

    @ParameterizedTest
    @CsvSource(value = {
        "PELVIS_TILT, 9, 6, 지난번보다 골반 기울기가 줄었어요.",
        "PELVIS_TILT, 9, 6.01, null",
        "PELVIS_TILT, -6, -9, 지난번보다 골반 기울기가 커졌어요.",
        "PELVIS_TILT, 6, 8.99, null",
        "PELVIS_SHIFT, 18, 12, 지난번보다 골반 쏠림이 줄었어요.",
        "PELVIS_SHIFT, 18, 12.01, null",
        "PELVIS_SHIFT, 12, 18, 지난번보다 골반 쏠림이 커졌어요.",
        "PELVIS_TILT, 7, -7, 지난번과 반대쪽으로 골반 기울기가 나타났어요.",
        "PELVIS_TILT, 12, -6, 지난번과 반대쪽으로 골반 기울기가 나타났어요.",
        "PELVIS_SHIFT, -12, 30, 지난번과 반대쪽으로 골반 쏠림이 나타났어요.",
        "PELVIS_TILT, -4, 7, 지난번보다 골반 기울기가 커졌어요.",
        "PELVIS_TILT, 7, 0, 지난번보다 골반 기울기가 줄었어요.",
        "PELVIS_TILT, 0, 4, null",
        "SHOULDER_TILT, 9, 6, 지난번보다 어깨 기울기가 줄었어요.",
        "KNEE_INWARD_DIFF, 9, 6, 지난번보다 좌우 무릎 모임 각도 차이가 줄었어요."
    }, nullValues = "null")
    void describesTheChangeOfOneItem(Metric metric, String before, String now, String text) {
        var result = compare(List.of(squat(metric, before)), List.of(squat(metric, now)));
        assertThat(result == null ? null : result.text()).isEqualTo(text);
    }

    @Test
    void ignoresAnItemThatWasUnsteadyEitherTime() {
        var unsteady = squat(PELVIS_TILT, "-15", "-15", "15", "15");
        var slight = squat(PELVIS_TILT, "9", "9", "9", "9");
        assertThat(compare(List.of(unsteady), List.of(slight))).isNull();
        assertThat(compare(List.of(slight), List.of(unsteady))).isNull();
    }

    @Test
    void usesOnlyARecordOfTheSameVersionWithin90Days() {
        var before = List.of(squat(PELVIS_TILT, "9"));
        var now = List.of(squat(PELVIS_TILT, "6"));
        Instant limit = NOW.minus(Duration.ofDays(90));
        assertThat(history.compare(Exercise.SQUAT, "1.1", NOW, now,
                new HistoryComparison.Previous(1, "1.1", limit, before)))
                .isEqualTo(new AnalysisResponse.Comparison(1, limit, "지난번보다 골반 기울기가 줄었어요."));
        assertThat(history.compare(Exercise.SQUAT, "1.1", NOW, now,
                new HistoryComparison.Previous(1, "1.1", limit.minusNanos(1000), before))).isNull();
        assertThat(history.compare(Exercise.SQUAT, "1.1", NOW, now,
                new HistoryComparison.Previous(1, "1.0", NOW, before))).isNull();
        assertThat(history.compare(Exercise.SQUAT, "1.1", NOW, now, null)).isNull();
    }

    @Test
    void prefersTheFocusThenTheLargestChangeThenTheProtocolOrder() {
        // 지금 먼저 고칠 항목은 골반 기울기(12°). 쏠림의 변화가 더 커도 먼저 고칠 항목을 말한다.
        var before = List.of(squat(PELVIS_TILT, "8"), squat(PELVIS_SHIFT, "40"));
        var now = List.of(squat(PELVIS_TILT, "12"), squat(PELVIS_SHIFT, "12"));
        assertThat(compare(before, now).text()).isEqualTo("지난번보다 골반 기울기가 커졌어요.");

        // 먼저 고칠 항목에 변화가 없으면 NOTABLE 기준으로 나눈 차이가 큰 것.
        before = List.of(squat(SHOULDER_TILT, "12"), squat(PELVIS_TILT, "8"), squat(PELVIS_SHIFT, "30"));
        now = List.of(squat(SHOULDER_TILT, "12"), squat(PELVIS_TILT, "0"), squat(PELVIS_SHIFT, "12"));
        assertThat(compare(before, now).text()).isEqualTo("지난번보다 골반 쏠림이 줄었어요.");

        // 둘 다 0.8로 같으면 조합 순서.
        before = List.of(squat(PELVIS_TILT, "8"), squat(PELVIS_SHIFT, "16"));
        now = List.of(squat(PELVIS_TILT, "0"), squat(PELVIS_SHIFT, "0"));
        assertThat(compare(before, now).text()).isEqualTo("지난번보다 골반 기울기가 줄었어요.");
    }

    @Test
    void addsThePhaseForExercisesWithTwoPhasesAndMatchesByPhase() {
        var before = List.of(reading(PELVIS_SHIFT, Phase.LIFT_OFF, "12"), reading(PELVIS_SHIFT, Phase.LOCKOUT, "20"));
        var now = List.of(reading(PELVIS_SHIFT, Phase.LIFT_OFF, "12"), reading(PELVIS_SHIFT, Phase.LOCKOUT, "12"));
        var previous = new HistoryComparison.Previous(1, "1.1", NOW, before);
        assertThat(history.compare(Exercise.DEADLIFT, "1.1", NOW, now, previous).text())
                .isEqualTo("다 일어섰을 때 지난번보다 골반 쏠림이 줄었어요.");

        var wrist = new HistoryComparison.Previous(1, "1.1", NOW,
                List.of(reading(WRIST_HEIGHT_DIFF, Phase.ASCENT_MID, "12")));
        assertThat(history.compare(Exercise.BENCH_PRESS, "1.1", NOW,
                List.of(reading(WRIST_HEIGHT_DIFF, Phase.ASCENT_MID, "20")), wrist).text())
                .isEqualTo("올리는 중간에 지난번보다 좌우 손목 높이 차이가 커졌어요.");
    }

    private AnalysisResponse.Comparison compare(List<Reading> before, List<Reading> now) {
        return history.compare(Exercise.SQUAT, "1.1", NOW, now,
                new HistoryComparison.Previous(1, "1.1", NOW.minusSeconds(60), before));
    }
}
