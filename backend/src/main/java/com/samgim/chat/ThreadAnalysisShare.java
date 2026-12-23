package com.samgim.chat;

import com.samgim.analysis.AnalysisShareChecker;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class ThreadAnalysisShare implements AnalysisShareChecker {
    private final JdbcClient jdbc;

    ThreadAnalysisShare(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isSharedWith(long analysisId, long trainerId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM feedback_messages m
                    JOIN feedback_threads t ON t.id = m.thread_id
                    WHERE m.analysis_id = :analysisId AND t.trainer_id = :trainerId
                      AND t.status IN ('REQUESTED', 'WAITING_ANSWER', 'ANSWERED', 'CLOSED'))
                    AND EXISTS (SELECT 1 FROM trainer_profiles
                                WHERE user_id = :trainerId AND approval_status = 'APPROVED')
                """)
                .param("analysisId", analysisId)
                .param("trainerId", trainerId)
                .query(Boolean.class)
                .single();
    }
}
