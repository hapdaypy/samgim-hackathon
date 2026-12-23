package com.samgim.analysis;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

import com.samgim.common.Exercise;

record AnalysisResponse(long id, Exercise exercise, String analyzerVersion, int repCount, Level overallLevel,
                        AnalysisRequest.Pain pain, List<Measurement> measurements,
                        AnalysisRequest.StartTilt startTilt, List<Integer> depths, Feedback feedback,
                        List<Notice> notices, Instant createdAt) {

    record Measurement(Metric metric, Phase phase, BigDecimal value, Unit unit, Level level, Direction direction,
                       int affectedReps, int timeMs) {
        static Measurement from(Metric metric, Phase phase, BigDecimal median, Level level, int affectedReps,
                                int timeMs) {
            return new Measurement(metric, phase, median.abs().setScale(1, RoundingMode.HALF_UP), metric.unit(),
                    level, directionOf(median, level), affectedReps, timeMs);
        }
    }

    record Feedback(FeedbackSource source, String summary, String good, Focus focus, List<String> tips,
                    Comparison comparison, Accessory accessory) {}

    record Focus(Metric metric, Phase phase, String text) {}

    record Comparison(long analysisId, Instant createdAt, String text) {}

    record Accessory(String code, String name, String how) {}

    record Notice(String code, String text) {}

    record Item(long id, Exercise exercise, String analyzerVersion, int repCount, Level overallLevel, List<Issue> issues,
                AnalysisRequest.Pain pain, Instant createdAt) {}

    record Issue(Metric metric, Phase phase, Level level, Direction direction) {}

    static Direction directionOf(BigDecimal median, Level level) {
        if (level == Level.BALANCED) {
            return null;
        }
        return median.signum() < 0 ? Direction.LEFT : Direction.RIGHT;
    }
}
