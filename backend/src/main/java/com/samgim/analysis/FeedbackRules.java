package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

import static com.samgim.analysis.FeedbackGenerator.DepthConsistency;
import static com.samgim.analysis.FeedbackGenerator.Trend;

@Component
class FeedbackRules {
    private final AnalysisProperties analysis;
    private final FeedbackProperties feedback;

    FeedbackRules(AnalysisProperties analysis, FeedbackProperties feedback) {
        this.analysis = analysis;
        this.feedback = feedback;
    }

    /** BALANCED가 아닌 항목을 고칠 순서대로. readings는 종목별 조합 순서여야 동점이 그 순서로 남는다. */
    List<Reading> priority(List<Reading> readings) {
        Comparator<Reading> notableFirst = Comparator.comparing(Reading::level, Comparator.reverseOrder());
        return readings.stream().filter(reading -> reading.level() != Level.BALANCED)
                .sorted(notableFirst.thenComparing((left, right) -> compareRatios(
                        right.median().abs(), right.metric().unit(), left.median().abs(), left.metric().unit())))
                .toList();
    }

    /** 각 크기를 단위의 NOTABLE 기준으로 나눈 값의 비교. 나누지 않고 교차해 곱해 오차가 없다. */
    int compareRatios(BigDecimal first, Unit firstUnit, BigDecimal second, Unit secondUnit) {
        return first.multiply(analysis.thresholds(secondUnit).notable())
                .compareTo(second.multiply(analysis.thresholds(firstUnit).notable()));
    }

    boolean steady(Reading reading) {
        return reading.values().stream().noneMatch(value -> reachesThreshold(reading.metric(), value));
    }

    boolean unsteady(Reading reading) {
        return reading.level() == Level.BALANCED && !steady(reading);
    }

    Trend trend(Reading reading) {
        var values = reading.values();
        if (reading.level() == Level.BALANCED || values.size() < 4) {
            return null;
        }
        int sign = reading.median().signum();
        if (values.stream().anyMatch(value -> value.signum() == -sign && reachesThreshold(reading.metric(), value))) {
            return null;
        }
        int size = values.size();
        BigDecimal first = values.get(0).add(values.get(1));
        BigDecimal last = values.get(size - 2).add(values.get(size - 1));
        // 두 회차의 합끼리 빼므로 기준도 두 배로 본다.
        BigDecimal increase = sign < 0 ? first.subtract(last) : last.subtract(first);
        BigDecimal limit = feedback.change(reading.metric().unit()).multiply(BigDecimal.TWO);
        if (increase.compareTo(limit) >= 0) {
            return Trend.INCREASING;
        }
        return increase.compareTo(limit.negate()) <= 0 ? Trend.DECREASING : Trend.STEADY;
    }

    DepthConsistency depthConsistency(List<Integer> depths) {
        if (depths == null || depths.size() < 2) {
            return null;
        }
        var statistics = depths.stream().mapToInt(Integer::intValue).summaryStatistics();
        return statistics.getMax() - statistics.getMin() >= feedback.depthGap()
                ? DepthConsistency.VARIED : DepthConsistency.STEADY;
    }

    private boolean reachesThreshold(Metric metric, BigDecimal value) {
        return value.abs().compareTo(analysis.thresholds(metric.unit()).slight()) >= 0;
    }
}
