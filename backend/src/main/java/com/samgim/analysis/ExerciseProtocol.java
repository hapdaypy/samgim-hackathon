package com.samgim.analysis;

import java.util.List;

import com.samgim.common.Exercise;

import static com.samgim.analysis.Metric.*;
import static com.samgim.analysis.Phase.*;

record ExerciseProtocol(List<Phase> phases, List<Metric> metrics) {
    private static final ExerciseProtocol SQUAT = new ExerciseProtocol(List.of(BOTTOM),
            List.of(SHOULDER_TILT, PELVIS_TILT, PELVIS_SHIFT, KNEE_INWARD_DIFF));
    private static final ExerciseProtocol DEADLIFT = new ExerciseProtocol(List.of(LIFT_OFF, LOCKOUT),
            List.of(SHOULDER_TILT, PELVIS_TILT, PELVIS_SHIFT));
    private static final ExerciseProtocol BENCH_PRESS = new ExerciseProtocol(List.of(BOTTOM, ASCENT_MID),
            List.of(WRIST_HEIGHT_DIFF, ELBOW_ANGLE_DIFF));

    static ExerciseProtocol forExercise(Exercise exercise) {
        return switch (exercise) {
            case SQUAT -> SQUAT;
            case DEADLIFT -> DEADLIFT;
            case BENCH_PRESS -> BENCH_PRESS;
        };
    }

    List<Key> keys() {
        return phases.stream()
                .flatMap(phase -> metrics.stream().map(metric -> new Key(metric, phase)))
                .toList();
    }

    record Key(Metric metric, Phase phase) {
        @Override
        public String toString() {
            return metric + "(" + phase + ")";
        }
    }
}
