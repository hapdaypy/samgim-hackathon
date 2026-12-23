package com.samgim.analysis;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class AnalysisDirectory {
    private final AnalysisRepository analyses;
    private final JdbcClient jdbc;

    AnalysisDirectory(AnalysisRepository analyses, JdbcClient jdbc) {
        this.analyses = analyses;
        this.jdbc = jdbc;
    }

    public boolean isOwnedBy(long analysisId, long memberId) {
        return analyses.findByIdAndUserId(analysisId, memberId).isPresent();
    }

    /** 승인 상태가 아닌 트레이너에게는 첨부한 측정 결과를 요약도 보여주지 않는다. */
    public boolean visibleTo(long userId) {
        return !jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM trainer_profiles
                               WHERE user_id = :userId AND approval_status <> 'APPROVED')
                """)
                .param("userId", userId)
                .query(Boolean.class)
                .single();
    }
}
