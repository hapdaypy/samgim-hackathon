package com.samgim.call;

import com.samgim.analysis.AnalysisShareChecker;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class CallAnalysisShare implements AnalysisShareChecker {
    private final JdbcClient jdbc;

    CallAnalysisShare(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isSharedWith(long analysisId, long trainerId) {
        return jdbc.sql("""
                SELECT (EXISTS (
                    SELECT 1 FROM call_requests r
                    JOIN call_assignments a ON a.call_request_id = r.id
                    WHERE r.analysis_id = :analysisId AND a.trainer_id = :trainerId
                      AND a.status IN ('PENDING', 'ACCEPTED')
                ) OR EXISTS (
                    SELECT 1 FROM call_requests
                    WHERE analysis_id = :analysisId AND trainer_id = :trainerId
                      AND status IN ('WAITING', 'TRAINER_READY', 'ACCEPTED')
                )) AND EXISTS (SELECT 1 FROM trainer_profiles
                               WHERE user_id = :trainerId AND approval_status = 'APPROVED')
                """)
                .param("analysisId", analysisId)
                .param("trainerId", trainerId)
                .query(Boolean.class)
                .single();
    }
}
