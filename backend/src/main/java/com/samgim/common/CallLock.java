package com.samgim.common;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 통화 상태를 바꾸는 트랜잭션을 한 줄로 세운다. 잠금은 트랜잭션이 끝날 때 풀린다. */
@Component
public class CallLock {
    private final JdbcClient jdbc;

    public CallLock(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void acquire() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("트랜잭션 안에서만 잠글 수 있습니다.");
        }
        jdbc.sql("SELECT pg_advisory_xact_lock(7264001)").query((row, number) -> number).single();
    }
}
