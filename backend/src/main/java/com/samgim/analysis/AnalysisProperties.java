package com.samgim.analysis;

import java.math.BigDecimal;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.analysis")
record AnalysisProperties(Thresholds degree, Thresholds percent, Duration feedbackTimeout) {
    AnalysisProperties {
        if (feedbackTimeout == null || feedbackTimeout.isZero() || feedbackTimeout.isNegative()) {
            throw new IllegalArgumentException("피드백 시간 제한은 양수여야 합니다.");
        }
    }

    Thresholds thresholds(Unit unit) {
        return unit == Unit.DEGREE ? degree : percent;
    }

    record Thresholds(BigDecimal slight, BigDecimal notable) {
        Thresholds {
            if (slight == null || notable == null || slight.signum() <= 0 || notable.compareTo(slight) <= 0) {
                throw new IllegalArgumentException("판정 기준은 양수이며 SLIGHT 기준이 NOTABLE 기준보다 작아야 합니다.");
            }
        }
    }
}
