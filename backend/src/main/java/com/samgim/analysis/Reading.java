package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.List;

/** 계산에 쓰는 항목 하나. median은 저장하는 중앙값, values는 회차 순서의 값이다. */
record Reading(Metric metric, Phase phase, BigDecimal median, Level level, int affectedReps,
               List<BigDecimal> values) {
    ExerciseProtocol.Key key() {
        return new ExerciseProtocol.Key(metric, phase);
    }

    Direction direction() {
        return AnalysisResponse.directionOf(median, level);
    }
}
