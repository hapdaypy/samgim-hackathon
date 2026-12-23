package com.samgim.chat;

import java.time.Instant;

import com.samgim.analysis.AnalysisSummary;
import com.samgim.common.Role;

record MessageResponse(long id, Role senderRole, String text, Video video, AnalysisSummary analysis, Target target,
                       Instant createdAt) {

    MessageResponse withoutAnalysis() {
        return new MessageResponse(id, senderRole, text, video, null, target, createdAt);
    }

    record Video(long id, String fileName, int durationMs, String url, Instant urlExpiresAt) {}

    record Target(long videoId, int timeMs) {}
}
