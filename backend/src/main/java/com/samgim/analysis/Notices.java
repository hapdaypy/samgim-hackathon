package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

@Component
class Notices {
    private static final int PAIN_STOP_LEVEL = 7;

    private final FeedbackProperties properties;

    Notices(FeedbackProperties properties) {
        this.properties = properties;
    }

    static boolean stopForPain(Integer painLevel) {
        return painLevel != null && painLevel >= PAIN_STOP_LEVEL;
    }

    List<AnalysisResponse.Notice> of(Integer painLevel, AnalysisRequest.StartTilt startTilt) {
        List<AnalysisResponse.Notice> notices = new ArrayList<>();
        if (stopForPain(painLevel)) {
            notices.add(new AnalysisResponse.Notice("PAIN_STOP", "통증이 심하면 운동을 멈추고 전문가와 상담하세요."));
        }
        if (startTiltNoticed(startTilt)) {
            boolean shoulder = startTilt.shoulder().abs().compareTo(startTilt.pelvis().abs()) >= 0;
            BigDecimal tilt = shoulder ? startTilt.shoulder() : startTilt.pelvis();
            notices.add(new AnalysisResponse.Notice("START_TILT", "서 있을 때도 " + (shoulder ? "어깨 " : "골반 ")
                    + (tilt.signum() > 0 ? "오른쪽" : "왼쪽") + "이 낮아 보여요. 카메라가 수평이었는지 확인해 보세요."));
        }
        return notices;
    }

    boolean startTiltNoticed(AnalysisRequest.StartTilt startTilt) {
        return startTilt != null && startTilt.shoulder().abs().max(startTilt.pelvis().abs())
                .compareTo(properties.startTiltNotice()) >= 0;
    }
}
