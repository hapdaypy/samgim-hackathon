package com.samgim.analysis;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

final class FeedbackFixtures {
    static final AnalysisProperties ANALYSIS = new AnalysisProperties(
            new AnalysisProperties.Thresholds(BigDecimal.valueOf(5), BigDecimal.TEN),
            new AnalysisProperties.Thresholds(BigDecimal.TEN, BigDecimal.valueOf(20)), Duration.ofSeconds(15));
    static final List<String> BANNED = List.of("진단", "질환", "질병", "디스크", "측만", "염증", "치료", "근력 부족",
            "근력이 부족", "근육이 약", "근력이 약", "손상", "허리가 굽", "상체를 숙", "깊이가 충분", "무게를 늘", "무게를 올");
    static final FeedbackProperties FEEDBACK = new FeedbackProperties(BigDecimal.valueOf(3), BigDecimal.valueOf(6), 10,
            Duration.ofDays(90), 20, BigDecimal.valueOf(5), BANNED);
    static final FeedbackRules RULES = new FeedbackRules(ANALYSIS, FEEDBACK);

    private FeedbackFixtures() {}

    /** 실제 판정기로 만든 항목. */
    static Reading reading(Metric metric, Phase phase, String... values) {
        var reps = Arrays.stream(values).map(value -> new AnalysisRequest.Rep(0, new BigDecimal(value))).toList();
        var result = new ImbalanceEvaluator(ANALYSIS)
                .evaluate(new AnalysisRequest.Measurement(metric, phase, reps));
        return new Reading(metric, phase, result.median(), result.level(), result.affectedReps(),
                reps.stream().map(AnalysisRequest.Rep::value).toList());
    }

    static Reading squat(Metric metric, String... values) {
        return reading(metric, Phase.BOTTOM, values);
    }
}
