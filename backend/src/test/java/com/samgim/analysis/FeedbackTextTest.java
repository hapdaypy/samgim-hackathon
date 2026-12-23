package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.List;

import com.samgim.common.Exercise;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static com.samgim.analysis.FeedbackFixtures.FEEDBACK;
import static com.samgim.analysis.FeedbackFixtures.reading;
import static com.samgim.analysis.FeedbackFixtures.squat;
import static com.samgim.analysis.Metric.*;
import static org.assertj.core.api.Assertions.assertThat;

class FeedbackTextTest {
    private final Notices notices = new Notices(FEEDBACK);

    @ParameterizedTest
    @CsvSource({
        "SQUAT, SHOULDER_TILT, 6, 어깨 오른쪽이 서 있을 때보다 약간 더 내려갔어요.",
        "SQUAT, SHOULDER_TILT, -12, 어깨 왼쪽이 서 있을 때보다 뚜렷하게 더 내려갔어요.",
        "SQUAT, PELVIS_TILT, -6, 골반 왼쪽이 서 있을 때보다 약간 더 내려갔어요.",
        "SQUAT, PELVIS_TILT, 12, 골반 오른쪽이 서 있을 때보다 뚜렷하게 더 내려갔어요.",
        "SQUAT, PELVIS_SHIFT, 12, 골반이 서 있을 때보다 오른쪽으로 약간 더 쏠렸어요.",
        "SQUAT, PELVIS_SHIFT, -25, 골반이 서 있을 때보다 왼쪽으로 뚜렷하게 더 쏠렸어요.",
        "SQUAT, KNEE_INWARD_DIFF, 6, 서 있을 때와 비교해 오른쪽 무릎이 반대쪽보다 약간 더 안으로 모였어요.",
        "SQUAT, KNEE_INWARD_DIFF, -12, 서 있을 때와 비교해 왼쪽 무릎이 반대쪽보다 뚜렷하게 더 안으로 모였어요.",
        "DEADLIFT, SHOULDER_TILT, 6, 어깨 오른쪽이 반대쪽보다 약간 낮았어요.",
        "DEADLIFT, SHOULDER_TILT, -12, 어깨 왼쪽이 반대쪽보다 뚜렷하게 낮았어요.",
        "DEADLIFT, PELVIS_TILT, -6, 골반 왼쪽이 반대쪽보다 약간 낮았어요.",
        "DEADLIFT, PELVIS_TILT, 12, 골반 오른쪽이 반대쪽보다 뚜렷하게 낮았어요.",
        "DEADLIFT, PELVIS_SHIFT, 12, 골반이 오른쪽으로 약간 쏠렸어요.",
        "DEADLIFT, PELVIS_SHIFT, -25, 골반이 왼쪽으로 뚜렷하게 쏠렸어요.",
        "BENCH_PRESS, WRIST_HEIGHT_DIFF, 12, 오른쪽 손목이 반대쪽보다 약간 낮았어요.",
        "BENCH_PRESS, WRIST_HEIGHT_DIFF, -25, 왼쪽 손목이 반대쪽보다 뚜렷하게 낮았어요."
    })
    void writesOneSentencePerItemSideAndDegree(Exercise exercise, Metric metric, String value, String sentence) {
        assertThat(FeedbackText.fact(exercise, squat(metric, value))).isEqualTo(sentence);
    }

    @Test
    void joinsAtMostThreeSentencesAndRepeatsThePhaseOnlyWhenItChanges() {
        var first = reading(PELVIS_TILT, Phase.LIFT_OFF, "12");
        var second = reading(PELVIS_TILT, Phase.LOCKOUT, "-11");
        var third = reading(SHOULDER_TILT, Phase.LOCKOUT, "6");
        var fourth = reading(PELVIS_SHIFT, Phase.LOCKOUT, "11");
        assertThat(FeedbackText.summary(Exercise.DEADLIFT, List.of(first, second, third, fourth), false))
                .isEqualTo("바닥에서 들 때 골반 오른쪽이 반대쪽보다 뚜렷하게 낮았어요. "
                        + "다 일어섰을 때 골반 왼쪽이 반대쪽보다 뚜렷하게 낮았어요. 어깨 오른쪽이 반대쪽보다 약간 낮았어요.")
                .doesNotContain("서 있을 때보다");
        assertThat(FeedbackText.summary(Exercise.DEADLIFT, List.of(first,
                reading(SHOULDER_TILT, Phase.LIFT_OFF, "6"), second), false))
                .isEqualTo("바닥에서 들 때 골반 오른쪽이 반대쪽보다 뚜렷하게 낮았어요. 어깨 오른쪽이 반대쪽보다 약간 낮았어요. "
                        + "다 일어섰을 때 골반 왼쪽이 반대쪽보다 뚜렷하게 낮았어요.");
    }

    @Test
    void saysNothingConsistentWasSeenWhenAllAreBalanced() {
        assertThat(FeedbackText.summary(Exercise.SQUAT, List.of(), false)).isEqualTo("일정한 불균형은 보이지 않았어요.");
        assertThat(FeedbackText.summary(Exercise.SQUAT, List.of(), true))
                .isEqualTo("움직이는 동안 한쪽으로 일정하게 더 치우치는 모습은 보이지 않았어요.");
    }

    @ParameterizedTest
    @CsvSource({
        "SQUAT, SHOULDER_TILT, 3, 어깨 기울기가 모든 반복에서 시작 자세와 비슷했어요.",
        "SQUAT, PELVIS_TILT, 1, 골반 기울기가 이번 동작에서 시작 자세와 비슷했어요.",
        "SQUAT, PELVIS_SHIFT, 3, 골반의 좌우 쏠림이 모든 반복에서 시작 자세와 비슷했어요.",
        "SQUAT, KNEE_INWARD_DIFF, 3, 좌우 무릎 모임 각도 차이가 모든 반복에서 시작 자세와 비슷했어요.",
        "DEADLIFT, SHOULDER_TILT, 3, 모든 반복에서 양쪽 어깨 높이가 비슷했어요.",
        "DEADLIFT, PELVIS_TILT, 1, 이번 동작에서 양쪽 골반 높이가 비슷했어요.",
        "DEADLIFT, PELVIS_SHIFT, 3, 모든 반복에서 골반이 가운데에 가까웠어요.",
        "DEADLIFT, PELVIS_SHIFT, 1, 이번 동작에서 골반이 가운데에 가까웠어요.",
        "BENCH_PRESS, WRIST_HEIGHT_DIFF, 3, 모든 반복에서 양쪽 손목 높이가 비슷했어요."
    })
    void praisesOnlyWhatWasMeasured(Exercise exercise, Metric metric, int reps, String sentence) {
        assertThat(FeedbackText.steadyFact(exercise, metric, reps)).isEqualTo(sentence);
    }

    @ParameterizedTest
    @EnumSource(value = Metric.class, names = "ELBOW_ANGLE_DIFF", mode = EnumSource.Mode.EXCLUDE)
    void offersTwoAccessoriesForEveryMeasuredMetric(Metric metric) {
        assertThat(AccessoryExercise.candidates(metric)).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource(value = {
        "4.99, -4.99, null",
        "5, 0, 어깨 오른쪽",
        "0, -5, 골반 왼쪽",
        "-6, 7, 골반 오른쪽",
        "-7, 6, 어깨 왼쪽",
        "-6, 6, 어깨 왼쪽"
    }, nullValues = "null")
    void noticesTheLargerStartTiltFromFiveDegrees(String shoulder, String pelvis, String part) {
        var tilt = new AnalysisRequest.StartTilt(new BigDecimal(shoulder), new BigDecimal(pelvis));
        assertThat(notices.of(null, tilt)).extracting(AnalysisResponse.Notice::text).containsExactlyElementsOf(
                part == null ? List.of() : List.of("서 있을 때도 " + part + "이 낮아 보여요. 카메라가 수평이었는지 확인해 보세요."));
    }

    @Test
    void putsPainStopBeforeStartTiltFromLevelSeven() {
        var tilt = new AnalysisRequest.StartTilt(BigDecimal.TEN, BigDecimal.ZERO);
        assertThat(notices.of(7, tilt)).extracting(AnalysisResponse.Notice::code)
                .containsExactly("PAIN_STOP", "START_TILT");
        assertThat(notices.of(6, null)).isEmpty();
        assertThat(notices.of(10, null)).containsExactly(
                new AnalysisResponse.Notice("PAIN_STOP", "통증이 심하면 운동을 멈추고 전문가와 상담하세요."));
    }
}
