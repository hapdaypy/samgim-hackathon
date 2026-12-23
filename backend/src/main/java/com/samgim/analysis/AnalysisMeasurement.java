package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "analysis_measurements")
class AnalysisMeasurement {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private long analysisId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Metric metric;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Phase phase;

    @Column(nullable = false, precision = 7, scale = 3)
    private BigDecimal medianValue;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Level level;

    @Column(nullable = false)
    private int affectedReps;

    @Column(nullable = false)
    private int timeMs;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<AnalysisRequest.Rep> repValues;

    protected AnalysisMeasurement() {}

    AnalysisMeasurement(long analysisId, AnalysisRequest.Measurement measurement, ImbalanceEvaluator.Result result) {
        this.analysisId = analysisId;
        metric = measurement.metric();
        phase = measurement.phase();
        repValues = measurement.reps();
        medianValue = result.median();
        level = result.level();
        affectedReps = result.affectedReps();
        timeMs = result.timeMs();
    }

    ExerciseProtocol.Key key() {
        return new ExerciseProtocol.Key(metric, phase);
    }

    Reading reading() {
        return new Reading(metric, phase, medianValue, level, affectedReps,
                repValues.stream().map(AnalysisRequest.Rep::value).toList());
    }

    AnalysisResponse.Measurement response() {
        return AnalysisResponse.Measurement.from(metric, phase, medianValue, level, affectedReps, timeMs);
    }
}
