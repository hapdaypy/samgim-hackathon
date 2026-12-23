package com.samgim.admin;

import java.time.Instant;
import java.util.List;

import com.samgim.common.Role;

/**
 * reports.evidence의 형식. 탈퇴할 때 만든다. 채팅 신고는 messages만, 통화 신고는 call만 있다.
 * 영상은 파일 이름만 남기고 측정 결과와 통증 기록은 복사하지 않는다.
 */
record ReportEvidence(List<Message> messages, Call call) {

    record Message(long id, Role senderRole, String text, String videoFileName, Instant createdAt) {}

    record Call(Instant createdAt, Instant connectedAt, Instant endedAt) {}
}
