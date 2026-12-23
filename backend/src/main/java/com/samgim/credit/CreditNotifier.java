package com.samgim.credit;

import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class CreditNotifier {
    private final EventExecutor executor;
    private final Connections connections;
    private final CreditReader reader;

    CreditNotifier(EventExecutor executor, Connections connections, CreditReader reader) {
        this.executor = executor;
        this.connections = connections;
        this.reader = reader;
    }

    @TransactionalEventListener
    void on(CreditNotice.Balance notice) {
        executor.execute(() -> connections.send(notice.memberId(), "CREDIT_UPDATED",
                reader.balance(notice.memberId())));
    }

    @TransactionalEventListener
    void on(CreditNotice.Earnings notice) {
        executor.execute(() -> connections.send(notice.trainerId(), "EARNINGS_UPDATED",
                reader.earnings(notice.trainerId())));
    }
}
