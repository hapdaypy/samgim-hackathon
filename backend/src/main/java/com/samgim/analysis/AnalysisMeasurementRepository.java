package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface AnalysisMeasurementRepository extends JpaRepository<AnalysisMeasurement, Long> {
    List<AnalysisMeasurement> findByAnalysisId(long analysisId);

    @Query("""
            select m.analysisId as analysisId, m.metric as metric, m.phase as phase,
                   m.level as level, m.medianValue as medianValue
            from AnalysisMeasurement m
            where m.analysisId in :analysisIds and m.level <> com.samgim.analysis.Level.BALANCED
            """)
    List<IssueRow> findIssues(List<Long> analysisIds);

    interface IssueRow {
        long getAnalysisId();
        Metric getMetric();
        Phase getPhase();
        Level getLevel();
        BigDecimal getMedianValue();
    }
}
