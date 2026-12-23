package com.samgim.inbox;

import java.time.Instant;

import com.samgim.analysis.AnalysisSummary;
import com.samgim.user.UserSummary;

public record InboxItem(InboxKind kind, long id, UserSummary member, InboxStatus status, String text,
                        AnalysisSummary analysis, Video video, Integer answerLimit, Long callId,
                        Instant requestedAt, Instant expiresAt) {

    /** 재생 주소는 주지 않는다. */
    public record Video(long id, String fileName) {}
}
