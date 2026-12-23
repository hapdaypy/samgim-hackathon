package com.samgim.call;

import com.samgim.inbox.InboxKind;

/** 커밋 뒤에 보낼 알림. 내용은 보낼 때 DB에서 읽는다. */
sealed interface CallNotice {
    record Member(long memberId, long requestId) implements CallNotice {}

    record MemberRemoved(long memberId, long requestId) implements CallNotice {}

    /** 곧 지울 통화라 커밋 뒤에 읽을 수 없어 내용을 담아 둔다. */
    record Ended(long userId, CallResponse call) implements CallNotice {}

    record Inbox(long trainerId, InboxKind kind, long id, Change change) implements CallNotice {}

    enum Change {
        CREATED,
        UPDATED,
        REMOVED
    }
}
