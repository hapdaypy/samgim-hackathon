package com.samgim.admin;

import java.time.Instant;

import com.samgim.common.Role;

/** 관리자에게 보여주는 증거. 측정 결과와 통증 기록을 담을 필드를 두지 않는다. */
record ReportMessage(long id, Role senderRole, String text, Video video, Target target, Instant createdAt) {

    /** 복사본에서 온 영상은 fileName만 있다. */
    record Video(Long id, String fileName, Integer durationMs, String url, Instant urlExpiresAt) {}

    record Target(long videoId, int timeMs) {}
}
