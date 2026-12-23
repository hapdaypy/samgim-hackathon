package com.samgim.chat;

import com.samgim.inbox.InboxKind;
import com.samgim.inbox.InboxReader;
import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class ChatNotifier {
    private final EventExecutor executor;
    private final Connections connections;
    private final ThreadReader reader;
    private final InboxReader inbox;

    ChatNotifier(EventExecutor executor, Connections connections, ThreadReader reader, InboxReader inbox) {
        this.executor = executor;
        this.connections = connections;
        this.reader = reader;
        this.inbox = inbox;
    }

    @TransactionalEventListener
    void on(ChatNotice.Inbox notice) {
        executor.execute(() -> send(notice));
    }

    @TransactionalEventListener
    void on(ChatNotice.ThreadUpdated notice) {
        executor.execute(() -> {
            var thread = reader.thread(notice.threadId());
            if (canSee(notice.userId(), thread)) {
                connections.send(notice.userId(), "THREAD_UPDATED", thread);
            }
        });
    }

    @TransactionalEventListener
    void on(ChatNotice.MessageCreated notice) {
        executor.execute(() -> {
            if (canSee(notice.recipientId(), reader.thread(notice.threadId()))) {
                connections.send(notice.recipientId(), "MESSAGE_CREATED",
                        new Created(notice.threadId(), reader.message(notice.messageId())));
            }
        });
    }

    private void send(ChatNotice.Inbox notice) {
        if (notice.change() == ChatNotice.Change.REMOVED) {
            remove(notice);
            return;
        }
        var item = inbox.find(notice.trainerId(), InboxKind.FEEDBACK, notice.threadId());
        if (notice.change() == ChatNotice.Change.CREATED) {
            item.ifPresent(found -> connections.send(notice.trainerId(), "REQUEST_CREATED", found));
        } else if (item.isPresent()) {
            connections.send(notice.trainerId(), "REQUEST_UPDATED", item.get());
        } else {
            remove(notice);
        }
    }

    private void remove(ChatNotice.Inbox notice) {
        connections.send(notice.trainerId(), "REQUEST_REMOVED",
                new Removed(InboxKind.FEEDBACK, notice.threadId()));
    }

    /** 보내기를 기다리는 사이에 거절·취소됐으면 트레이너는 더 이상 대화를 볼 수 없다. */
    private static boolean canSee(long userId, ThreadResponse thread) {
        return userId == thread.member().id()
                || thread.status() != ThreadStatus.DECLINED && thread.status() != ThreadStatus.CANCELED;
    }

    private record Created(long threadId, MessageResponse message) {}

    private record Removed(InboxKind kind, long id) {}
}
