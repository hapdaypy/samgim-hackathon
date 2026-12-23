package com.samgim.analysis;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.analysis.feedback")
record FeedbackProperties(BigDecimal degreeChange, BigDecimal percentChange, int depthGap, Duration compareMaxAge,
                          int dailyLimit, BigDecimal startTiltNotice, List<String> bannedWords) {
    FeedbackProperties {
        if (degreeChange == null || degreeChange.signum() <= 0 || percentChange == null || percentChange.signum() <= 0
                || depthGap <= 0 || compareMaxAge == null || compareMaxAge.isNegative() || dailyLimit < 0
                || startTiltNotice == null || startTiltNotice.signum() <= 0
                || bannedWords == null || bannedWords.isEmpty()) {
            throw new IllegalArgumentException("AI 피드백 설정을 확인해 주세요.");
        }
        bannedWords = List.copyOf(bannedWords);
    }

    BigDecimal change(Unit unit) {
        return unit == Unit.DEGREE ? degreeChange : percentChange;
    }
}
