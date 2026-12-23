package com.samgim.chat;

/** 커밋 뒤에 보낼 알림. 내용은 보낼 때 DB에서 읽는다. */
sealed interface ChatNotice {
    record Inbox(long trainerId, long threadId, Change change) implements ChatNotice {}

    record ThreadUpdated(long userId, long threadId) implements ChatNotice {}

    record ThreadRemoved(long userId, long threadId) implements ChatNotice {}

    record MessageCreated(long recipientId, long threadId, long messageId) implements ChatNotice {}

    enum Change {
        CREATED,
        UPDATED,
        REMOVED
    }
}
