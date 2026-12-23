package com.samgim.call;

import com.samgim.inbox.InboxKind;

/** 커밋 뒤에 보낼 알림. 내용은 보낼 때 DB에서 읽는다. */
sealed interface CallNotice {
    record Member(long memberId, long requestId) implements CallNotice {}

    record Inbox(long trainerId, InboxKind kind, long id, Change change) implements CallNotice {}

    enum Change {
        CREATED,
        UPDATED,
        REMOVED
    }
}
