package com.samgim.call;

import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class CallUpdates {
    private final EventExecutor executor;
    private final Connections connections;
    private final CallReader reader;

    CallUpdates(EventExecutor executor, Connections connections, CallReader reader) {
        this.executor = executor;
        this.connections = connections;
        this.reader = reader;
    }

    @TransactionalEventListener
    void on(CallChanged changed) {
        executor.execute(() -> reader.find(changed.callId()).ifPresent(call -> {
            connections.send(call.member().id(), "CALL_UPDATED", call);
            connections.send(call.trainer().id(), "CALL_UPDATED", call);
        }));
    }
}
