package com.samgim.analysis;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

import com.samgim.common.Exercise;

record AnalysisResponse(long id, Exercise exercise, int repCount, Level overallLevel, AnalysisRequest.Pain pain,
                        List<Measurement> measurements, Feedback feedback, Instant createdAt) {

    record Measurement(Metric metric, Phase phase, BigDecimal value, Unit unit, Level level, Direction direction,
                       int affectedReps, int timeMs) {
        static Measurement from(Metric metric, Phase phase, BigDecimal median, Level level, int affectedReps,
                                int timeMs) {
            return new Measurement(metric, phase, median.abs().setScale(1, RoundingMode.HALF_UP), metric.unit(),
                    level, directionOf(median, level), affectedReps, timeMs);
        }

        FeedbackGenerator.Issue feedbackIssue() {
            return new FeedbackGenerator.Issue(metric, phase, value, unit, direction, affectedReps, level);
        }
    }

    record Feedback(FeedbackSource source, String summary, List<String> tips) {}

    record Item(long id, Exercise exercise, int repCount, Level overallLevel, List<Issue> issues,
                AnalysisRequest.Pain pain, Instant createdAt) {}

    record Issue(Metric metric, Phase phase, Level level, Direction direction) {}

    static Direction directionOf(BigDecimal median, Level level) {
        if (level == Level.BALANCED) {
            return null;
        }
        return median.signum() < 0 ? Direction.LEFT : Direction.RIGHT;
    }
}
