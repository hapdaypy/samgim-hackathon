package com.samgim.analysis;

import java.math.BigDecimal;

public enum Metric {
    SHOULDER_TILT(Unit.DEGREE, 90, "어깨 기울기"),
    PELVIS_TILT(Unit.DEGREE, 90, "골반 기울기"),
    PELVIS_SHIFT(Unit.PERCENT, 200, "골반 쏠림"),
    KNEE_INWARD_DIFF(Unit.DEGREE, 90, "좌우 무릎 모임 각도 차이"),
    WRIST_HEIGHT_DIFF(Unit.PERCENT, 200, "좌우 손목 높이 차이"),
    ELBOW_ANGLE_DIFF(Unit.DEGREE, 180, "좌우 팔꿈치 각도 차이");

    private final Unit unit;
    private final BigDecimal maxMagnitude;
    private final String label;

    Metric(Unit unit, int maxMagnitude, String label) {
        this.unit = unit;
        this.maxMagnitude = BigDecimal.valueOf(maxMagnitude);
        this.label = label;
    }

    public Unit unit() {
        return unit;
    }

    BigDecimal maxMagnitude() {
        return maxMagnitude;
    }

    public String label() {
        return label;
    }
}
