package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.Comparator;

import org.springframework.stereotype.Component;

import static com.samgim.analysis.AnalysisRequest.Measurement;
import static com.samgim.analysis.AnalysisRequest.Rep;

@Component
class ImbalanceEvaluator {
    private final AnalysisProperties properties;

    ImbalanceEvaluator(AnalysisProperties properties) {
        this.properties = properties;
    }

    Result evaluate(Measurement measurement) {
        var reps = measurement.reps();
        var sorted = reps.stream().map(Rep::value).sorted().toList();
        int middle = sorted.size() / 2;
        BigDecimal median = sorted.get(middle);
        if (sorted.size() % 2 == 0) {
            median = median.add(sorted.get(middle - 1)).divide(BigDecimal.TWO);
        }

        var thresholds = switch (measurement.metric().unit()) {
            case DEGREE -> properties.degree();
            case PERCENT -> properties.percent();
        };
        BigDecimal magnitude = median.abs();
        Level level = Level.BALANCED;
        int affected = 0;
        if (magnitude.compareTo(thresholds.slight()) >= 0) {
            int sign = median.signum();
            int count = (int) reps.stream()
                    .filter(rep -> rep.value().signum() == sign && rep.value().abs().compareTo(thresholds.slight()) >= 0)
                    .count();
            if (count * 2 > reps.size()) {
                level = magnitude.compareTo(thresholds.notable()) >= 0 ? Level.NOTABLE : Level.SLIGHT;
                affected = count;
            }
        }

        BigDecimal target = median;
        int timeMs = reps.stream()
                .min(Comparator.comparing((Rep rep) -> rep.value().subtract(target).abs())
                        .thenComparingInt(Rep::timeMs))
                .orElseThrow().timeMs();
        return new Result(median, level, affected, timeMs);
    }

    record Result(BigDecimal median, Level level, int affectedReps, int timeMs) {}
}
