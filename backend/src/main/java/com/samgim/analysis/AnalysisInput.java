package com.samgim.analysis;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.samgim.common.ApiException;
import com.samgim.common.Exercise;
import com.samgim.common.InvalidInput;

import static com.samgim.analysis.AnalysisRequest.Measurement;
import static com.samgim.analysis.AnalysisRequest.Rep;
import static com.samgim.analysis.ExerciseProtocol.Key;

final class AnalysisInput {
    private AnalysisInput() {}

    static List<Measurement> normalize(AnalysisRequest request) {
        var protocol = ExerciseProtocol.forExercise(request.exercise());
        var required = protocol.keys();
        Map<Key, Measurement> submitted = new HashMap<>();
        for (int index = 0; index < request.measurements().size(); index++) {
            var measurement = request.measurements().get(index);
            Key key = measurement.key();
            if (!required.contains(key)) {
                throw invalid("measurements", request.exercise() + "에 허용되지 않는 " + key + "입니다.");
            }
            if (submitted.putIfAbsent(key, normalizeReps(measurement, index)) != null) {
                throw invalid("measurements", key + " 항목이 중복되었습니다.");
            }
        }

        List<Measurement> ordered = new ArrayList<>();
        for (Key key : required) {
            var measurement = submitted.get(key);
            if (measurement == null) {
                throw invalid("measurements", request.exercise() + "에 필요한 " + key + "가 없습니다.");
            }
            ordered.add(measurement);
        }
        validateTiming(ordered, protocol.phases());
        validateSquatFields(request, ordered.getFirst().reps().size());
        return ordered;
    }

    static AnalysisRequest.StartTilt startTilt(AnalysisRequest request) {
        var tilt = request.startTilt();
        return tilt == null ? null : new AnalysisRequest.StartTilt(round(tilt.shoulder()), round(tilt.pelvis()));
    }

    private static void validateSquatFields(AnalysisRequest request, int repCount) {
        boolean squat = request.exercise() == Exercise.SQUAT;
        if (!squat && request.startTilt() != null) {
            throw invalid("startTilt", "스쿼트에서만 보낼 수 있습니다.");
        }
        if (request.depths() == null) {
            return;
        }
        if (!squat) {
            throw invalid("depths", "스쿼트에서만 보낼 수 있습니다.");
        }
        if (request.depths().size() != repCount) {
            throw invalid("depths", "깊이의 개수가 회차 개수와 같아야 합니다.");
        }
    }

    private static Measurement normalizeReps(Measurement measurement, int index) {
        List<Rep> rounded = new ArrayList<>();
        int previousTime = -1;
        BigDecimal max = measurement.metric().maxMagnitude();
        for (int repIndex = 0; repIndex < measurement.reps().size(); repIndex++) {
            Rep rep = measurement.reps().get(repIndex);
            String field = "measurements[" + index + "].reps[" + repIndex + "]";
            if (rep.timeMs() <= previousTime) {
                throw invalid(field + ".timeMs", "회차 시각은 중복 없이 오름차순이어야 합니다.");
            }
            if (rep.value().abs().compareTo(max) > 0) {
                throw invalid(field + ".value", "측정값은 -" + max + " 이상 " + max + " 이하여야 합니다.");
            }
            rounded.add(new Rep(rep.timeMs(), round(rep.value())));
            previousTime = rep.timeMs();
        }
        return new Measurement(measurement.metric(), measurement.phase(), List.copyOf(rounded));
    }

    static BigDecimal round(BigDecimal value) {
        // Very small exponents can be rounded without expanding the decimal scale.
        return value.abs().compareTo(new BigDecimal("0.005")) < 0
                ? BigDecimal.ZERO.setScale(2) : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static void validateTiming(List<Measurement> measurements, List<Phase> phases) {
        int repCount = measurements.getFirst().reps().size();
        Map<Phase, List<Integer>> times = new EnumMap<>(Phase.class);
        for (Measurement measurement : measurements) {
            if (measurement.reps().size() != repCount) {
                throw invalid("measurements", "모든 측정 항목의 회차 개수가 같아야 합니다.");
            }
            var repTimes = measurement.reps().stream().map(Rep::timeMs).toList();
            var previous = times.putIfAbsent(measurement.phase(), repTimes);
            if (previous != null && !previous.equals(repTimes)) {
                throw invalid("measurements", "같은 측정 시점의 회차 시각이 모두 같아야 합니다.");
            }
        }
        if (phases.size() == 2) {
            var first = times.get(phases.getFirst());
            var second = times.get(phases.getLast());
            for (int i = 0; i < repCount; i++) {
                if (first.get(i) >= second.get(i) || (i > 0 && second.get(i - 1) >= first.get(i))) {
                    throw invalid("measurements", "회차 안의 시점 순서와 회차 사이의 시각을 확인해 주세요.");
                }
            }
        }
    }

    static ApiException invalid(String field, String reason) {
        return InvalidInput.field(field, reason);
    }
}
