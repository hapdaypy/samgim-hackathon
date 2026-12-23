package com.samgim.report;

import com.samgim.common.InvalidInput;
import com.samgim.common.StrictLong;
import com.samgim.common.StrictString;
import com.samgim.common.Texts;
import tools.jackson.databind.annotation.JsonDeserialize;

record CreateReportRequest(
        @JsonDeserialize(using = StrictLong.class) Long targetUserId,
        @JsonDeserialize(using = StrictLong.class) Long threadId,
        @JsonDeserialize(using = StrictLong.class) Long callId,
        @JsonDeserialize(using = StrictString.class) String reason,
        @JsonDeserialize(using = StrictString.class) String description) {

    private static final int MAX_DESCRIPTION = 2000;

    CreateReportRequest validated() {
        if (targetUserId == null || targetUserId <= 0) {
            throw InvalidInput.field("targetUserId", "신고할 상대를 지정해 주세요.");
        }
        if ((threadId == null) == (callId == null)) {
            throw InvalidInput.field("threadId", "대화나 통화 중 하나만 지정해 주세요.");
        }
        if (threadId != null && threadId <= 0) {
            throw InvalidInput.field("threadId", "ID는 양의 정수여야 합니다.");
        }
        if (callId != null && callId <= 0) {
            throw InvalidInput.field("callId", "ID는 양의 정수여야 합니다.");
        }
        if (ReportReason.from(reason) == null) {
            throw InvalidInput.field("reason", "신고 사유를 선택해 주세요.");
        }
        String text = description == null ? null : description.strip();
        if (text != null && text.isEmpty()) {
            text = null;
        }
        if (text != null && (Texts.length(text) > MAX_DESCRIPTION || Texts.hasNul(text))) {
            throw InvalidInput.field("description", "설명은 2000자 이하여야 합니다.");
        }
        if (text == null && ReportReason.from(reason) == ReportReason.OTHER) {
            throw InvalidInput.field("description", "기타를 고르면 설명을 입력해 주세요.");
        }
        return new CreateReportRequest(targetUserId, threadId, callId, reason, text);
    }
}
