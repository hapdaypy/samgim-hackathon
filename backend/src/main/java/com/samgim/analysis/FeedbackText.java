package com.samgim.analysis;

import java.util.ArrayList;
import java.util.List;

import com.samgim.common.Exercise;

/** 서버가 만드는 문장. */
final class FeedbackText {
    private static final String NOTHING = "일정한 불균형은 보이지 않았어요.";
    private static final String NOTHING_WHILE_MOVING = "움직이는 동안 한쪽으로 일정하게 더 치우치는 모습은 보이지 않았어요.";

    private FeedbackText() {}

    static String summary(Exercise exercise, List<Reading> priority, boolean startTiltNoticed) {
        if (priority.isEmpty()) {
            return startTiltNoticed ? NOTHING_WHILE_MOVING : NOTHING;
        }
        List<String> sentences = new ArrayList<>();
        Phase previous = null;
        for (Reading reading : priority.subList(0, Math.min(3, priority.size()))) {
            sentences.add(reading.phase() == previous ? fact(exercise, reading) : timed(exercise, reading));
            previous = reading.phase();
        }
        return String.join(" ", sentences);
    }

    /** 시점을 앞에 붙인 문장. */
    static String timed(Exercise exercise, Reading reading) {
        return phase(reading.phase()) + " " + fact(exercise, reading);
    }

    static String fact(Exercise exercise, Reading reading) {
        String side = reading.direction() == Direction.RIGHT ? "오른쪽" : "왼쪽";
        String degree = reading.level() == Level.SLIGHT ? "약간" : "뚜렷하게";
        // 스쿼트의 값만 서 있을 때와의 차이다.
        boolean squat = exercise == Exercise.SQUAT;
        return switch (reading.metric()) {
            case SHOULDER_TILT -> squat
                    ? "어깨 " + side + "이 서 있을 때보다 " + degree + " 더 내려갔어요."
                    : "어깨 " + side + "이 반대쪽보다 " + degree + " 낮았어요.";
            case PELVIS_TILT -> squat
                    ? "골반 " + side + "이 서 있을 때보다 " + degree + " 더 내려갔어요."
                    : "골반 " + side + "이 반대쪽보다 " + degree + " 낮았어요.";
            case PELVIS_SHIFT -> squat
                    ? "골반이 서 있을 때보다 " + side + "으로 " + degree + " 더 쏠렸어요."
                    : "골반이 " + side + "으로 " + degree + " 쏠렸어요.";
            case KNEE_INWARD_DIFF -> "서 있을 때와 비교해 " + side + " 무릎이 반대쪽보다 " + degree + " 더 안으로 모였어요.";
            case WRIST_HEIGHT_DIFF -> side + " 손목이 반대쪽보다 " + degree + " 낮았어요.";
            case ELBOW_ANGLE_DIFF -> throw new IllegalArgumentException("더 이상 재지 않는 항목입니다.");
        };
    }

    static String steadyFact(Exercise exercise, Metric metric, int repCount) {
        String every = repCount == 1 ? "이번 동작에서" : "모든 반복에서";
        if (exercise == Exercise.SQUAT) {
            return subject(name(metric)) + " " + every + " 시작 자세와 비슷했어요.";
        }
        if (metric == Metric.PELVIS_SHIFT) {
            return every + " 골반이 가운데에 가까웠어요.";
        }
        String part = switch (metric) {
            case SHOULDER_TILT -> "어깨";
            case PELVIS_TILT -> "골반";
            case WRIST_HEIGHT_DIFF -> "손목";
            default -> throw new IllegalArgumentException("균형 문장이 없는 항목입니다.");
        };
        return every + " 양쪽 " + part + " 높이가 비슷했어요.";
    }

    static String comparison(Exercise exercise, Reading reading, HistoryComparison.Kind kind) {
        String name = subject(reading.metric().label());
        String sentence = switch (kind) {
            case IMPROVED -> "지난번보다 " + name + " 줄었어요.";
            case WORSENED -> "지난번보다 " + name + " 커졌어요.";
            case SIDE_CHANGED -> "지난번과 반대쪽으로 " + name + " 나타났어요.";
        };
        return ExerciseProtocol.forExercise(exercise).phases().size() == 2
                ? phase(reading.phase()) + " " + sentence : sentence;
    }

    static String name(Metric metric) {
        return metric == Metric.PELVIS_SHIFT ? "골반의 좌우 쏠림" : metric.label();
    }

    static String phase(Phase phase) {
        return switch (phase) {
            case BOTTOM -> "가장 내려갔을 때";
            case LIFT_OFF -> "바닥에서 들 때";
            case LOCKOUT -> "다 일어섰을 때";
            case ASCENT_MID -> "올리는 중간에";
        };
    }

    private static String subject(String noun) {
        boolean finalConsonant = (noun.charAt(noun.length() - 1) - '가') % 28 != 0;
        return noun + (finalConsonant ? "이" : "가");
    }
}
