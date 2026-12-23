package com.samgim.call;

import java.util.Set;

import com.samgim.trainer.TrainerBusySource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class CallBusyTrainers implements TrainerBusySource {
    private final JdbcClient jdbc;

    CallBusyTrainers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<Long> busyTrainerIds() {
        return jdbc.sql("""
                SELECT trainer_id FROM calls WHERE status IN ('CONNECTING', 'IN_PROGRESS')
                UNION
                SELECT trainer_id FROM call_requests WHERE status = 'TRAINER_READY'
                """)
                .query(Long.class)
                .set();
    }
}
