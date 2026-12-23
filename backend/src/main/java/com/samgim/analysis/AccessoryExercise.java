package com.samgim.analysis;

import java.util.List;

/** 보조 운동 목록. 기록에 쓰인 code는 지우지 말고 candidates에서만 뺀다. */
enum AccessoryExercise {
    SUITCASE_CARRY("한 손 들고 걷기", "한 손에 가벼운 덤벨을 들고 몸이 기울지 않게 걸어요. 양쪽을 번갈아 해요."),
    SIDE_PLANK("사이드 플랭크", "옆으로 누워 팔꿈치로 몸을 받치고 몸을 일직선으로 유지해요. 양쪽을 같은 시간만큼 해요."),
    SPLIT_SQUAT("스플릿 스쿼트", "한 발을 앞에 두고 천천히 내려갔다 올라와요. 양쪽을 같은 횟수로 해요."),
    PAUSE_GOBLET_SQUAT("멈춤 고블릿 스쿼트", "가벼운 덤벨을 가슴 앞에 들고 앉아서 잠깐 멈췄다 일어나요."),
    BAND_SIDE_WALK("밴드 옆으로 걷기", "무릎 위에 밴드를 걸고 무릎이 모이지 않게 옆으로 걸어요. 양쪽으로 같은 걸음만큼 해요."),
    STEP_UP("스텝업", "낮은 상자에 한 발을 올리고 천천히 올라섰다 내려와요. 양쪽을 같은 횟수로 해요."),
    EMPTY_BAR_PAUSE_BENCH("빈 바 멈춤 벤치프레스", "빈 바로 가슴 가까이에서 잠깐 멈췄다가 양손을 함께 밀어요."),
    DUMBBELL_BENCH("덤벨 벤치프레스", "가벼운 덤벨을 양손에 들고 같은 속도로 내렸다 밀어요.");

    private final String label;
    private final String how;

    AccessoryExercise(String label, String how) {
        this.label = label;
        this.how = how;
    }

    String label() {
        return label;
    }

    String how() {
        return how;
    }

    static List<AccessoryExercise> candidates(Metric metric) {
        return switch (metric) {
            case SHOULDER_TILT -> List.of(SUITCASE_CARRY, SIDE_PLANK);
            case PELVIS_TILT -> List.of(SPLIT_SQUAT, SIDE_PLANK);
            case PELVIS_SHIFT -> List.of(SPLIT_SQUAT, PAUSE_GOBLET_SQUAT);
            case KNEE_INWARD_DIFF -> List.of(BAND_SIDE_WALK, STEP_UP);
            case WRIST_HEIGHT_DIFF -> List.of(EMPTY_BAR_PAUSE_BENCH, DUMBBELL_BENCH);
            case ELBOW_ANGLE_DIFF -> List.of();
        };
    }
}
