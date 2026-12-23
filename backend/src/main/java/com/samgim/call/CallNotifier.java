package com.samgim.call;

import com.samgim.inbox.InboxKind;
import com.samgim.inbox.InboxReader;
import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class CallNotifier {
    private final EventExecutor executor;
    private final Connections connections;
    private final CallRequestReader requests;
    private final InboxReader inbox;

    CallNotifier(EventExecutor executor, Connections connections, CallRequestReader requests, InboxReader inbox) {
        this.executor = executor;
        this.connections = connections;
        this.requests = requests;
        this.inbox = inbox;
    }

    @TransactionalEventListener
    void on(CallNotice.Member notice) {
        executor.execute(() -> requests.find(notice.requestId())
                .ifPresent(request -> connections.send(notice.memberId(), "CALL_REQUEST_UPDATED", request)));
    }

    @TransactionalEventListener
    void on(CallNotice.Inbox notice) {
        executor.execute(() -> send(notice));
    }

    @TransactionalEventListener
    void on(CallNotice.MemberRemoved notice) {
        executor.execute(() -> connections.send(notice.memberId(), "CALL_REQUEST_REMOVED",
                new RequestRemoved(notice.requestId())));
    }

    @TransactionalEventListener
    void on(CallNotice.Ended notice) {
        executor.execute(() -> connections.send(notice.userId(), "CALL_UPDATED", notice.call()));
    }

    private void send(CallNotice.Inbox notice) {
        if (notice.change() == CallNotice.Change.REMOVED) {
            remove(notice);
            return;
        }
        var item = inbox.find(notice.trainerId(), notice.kind(), notice.id());
        if (notice.change() == CallNotice.Change.CREATED) {
            item.ifPresent(found -> connections.send(notice.trainerId(), "REQUEST_CREATED", found));
        } else if (item.isPresent()) {
            connections.send(notice.trainerId(), "REQUEST_UPDATED", item.get());
        } else {
            remove(notice);
        }
    }

    private void remove(CallNotice.Inbox notice) {
        connections.send(notice.trainerId(), "REQUEST_REMOVED", new Removed(notice.kind(), notice.id()));
    }

    record Removed(InboxKind kind, long id) {}

    record RequestRemoved(long id) {}
}
