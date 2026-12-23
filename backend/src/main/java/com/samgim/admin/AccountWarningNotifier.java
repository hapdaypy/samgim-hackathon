package com.samgim.admin;

import java.time.Instant;

import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class AccountWarningNotifier {
    private final Connections connections;
    private final EventExecutor executor;

    AccountWarningNotifier(Connections connections, EventExecutor executor) {
        this.connections = connections;
        this.executor = executor;
    }

    @TransactionalEventListener
    void warned(AccountWarned event) {
        executor.execute(() -> connections.send(event.userId(), "ACCOUNT_WARNING",
                new Warning(event.reason(), event.warnedAt())));
    }

    private record Warning(String reason, Instant warnedAt) {}
}
