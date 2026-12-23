package com.samgim.analysis;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class ImbalanceEvaluatorTest {
    private final ImbalanceEvaluator evaluator = new ImbalanceEvaluator(new AnalysisProperties(
            new AnalysisProperties.Thresholds(BigDecimal.valueOf(5), BigDecimal.TEN),
            new AnalysisProperties.Thresholds(BigDecimal.TEN, BigDecimal.valueOf(20)),
            Duration.ofSeconds(15)));

    @ParameterizedTest
    @CsvSource({
        "PELVIS_TILT, 4.99, BALANCED",
        "PELVIS_TILT, 5, SLIGHT",
        "PELVIS_TILT, 9.99, SLIGHT",
        "PELVIS_TILT, 10, NOTABLE",
        "PELVIS_SHIFT, 9.99, BALANCED",
        "PELVIS_SHIFT, 10, SLIGHT",
        "PELVIS_SHIFT, 19.99, SLIGHT",
        "PELVIS_SHIFT, 20, NOTABLE"
    })
    void classifiesThresholdsByUnit(Metric metric, String value, Level expected) {
        assertThat(evaluate(metric, value, value, value).level()).isEqualTo(expected);
    }

    @Test
    void calculatesTheExactEvenMedianAndChoosesTheEarlierRepOnATie() {
        var result = evaluate(Metric.PELVIS_TILT, "7.02", "6.00", "7.01", "8.00");
        assertThat(result.median()).isEqualByComparingTo("7.015");
        assertThat(result.timeMs()).isEqualTo(100);
        assertThat(result.affectedReps()).isEqualTo(4);
    }

    @Test
    void downgradesToBalancedWhenOnlyHalfTheRepsMeetTheThreshold() {
        var result = evaluate(Metric.PELVIS_TILT, "-2", "0", "10", "12");
        assertThat(result.median()).isEqualByComparingTo("5");
        assertThat(result.level()).isEqualTo(Level.BALANCED);
        assertThat(result.affectedReps()).isZero();
        assertThat(response(result).direction()).isNull();
    }

    @Test
    void roundsTheDisplayValueAfterClassification() {
        var result = evaluate(Metric.PELVIS_TILT, "4.99", "4.99", "5.00", "5.00");
        assertThat(result.median()).isEqualByComparingTo("4.995");
        assertThat(result.level()).isEqualTo(Level.BALANCED);
        assertThat(response(result).value()).isEqualTo(new BigDecimal("5.0"));
    }

    @Test
    void roundsIncomingMeasurementsBeforeClassification() {
        var result = evaluate(Metric.PELVIS_TILT, "4.995", "4.995", "4.995");
        assertThat(result.median()).isEqualTo(new BigDecimal("5.00"));
        assertThat(result.level()).isEqualTo(Level.SLIGHT);
        assertThat(result.affectedReps()).isEqualTo(3);
    }

    @Test
    void negativeMedianPointsLeftAndCountsOnlyMatchingReps() {
        var result = evaluate(Metric.PELVIS_TILT, "-12", "15", "-10", "-13", "-1");
        assertThat(response(result).direction()).isEqualTo(Direction.LEFT);
        assertThat(result.level()).isEqualTo(Level.NOTABLE);
        assertThat(result.affectedReps()).isEqualTo(3);
    }

    private ImbalanceEvaluator.Result evaluate(Metric metric, String... values) {
        List<AnalysisRequest.Rep> reps = IntStream.range(0, values.length)
                .mapToObj(index -> new AnalysisRequest.Rep((index + 1) * 100,
                        AnalysisInput.round(new BigDecimal(values[index]))))
                .toList();
        return evaluator.evaluate(new AnalysisRequest.Measurement(metric, Phase.BOTTOM, reps));
    }

    private AnalysisResponse.Measurement response(ImbalanceEvaluator.Result result) {
        return AnalysisResponse.Measurement.from(Metric.PELVIS_TILT, Phase.BOTTOM, result.median(), result.level(),
                result.affectedReps(), result.timeMs());
    }
}
