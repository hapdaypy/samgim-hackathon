package com.samgim.analysis;

import java.time.Instant;
import java.util.List;

import com.samgim.common.Exercise;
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
@Table(name = "analyses")
class Analysis {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Exercise exercise;

    @Column(nullable = false)
    private int repCount;

    @Column(nullable = false, length = 20)
    private String analyzerVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Level overallLevel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FeedbackSource feedbackSource;

    @Column(nullable = false, length = 500)
    private String feedbackSummary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<String> feedbackTips;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private PainPart painPart;

    private Short painLevel;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private PainTiming painTiming;

    @Column(nullable = false)
    private Instant createdAt;

    protected Analysis() {}

    Analysis(long userId, AnalysisRequest request, int repCount, Level level, AnalysisResponse.Feedback feedback,
             Instant createdAt) {
        this.userId = userId;
        exercise = request.exercise();
        analyzerVersion = request.analyzerVersion();
        this.repCount = repCount;
        overallLevel = level;
        feedbackSource = feedback.source();
        feedbackSummary = feedback.summary();
        feedbackTips = feedback.tips();
        if (request.pain() != null) {
            painPart = request.pain().part();
            painLevel = request.pain().level().shortValue();
            painTiming = request.pain().timing();
        }
        this.createdAt = createdAt;
    }

    long id() {
        return id;
    }

    Exercise exercise() {
        return exercise;
    }

    Instant createdAt() {
        return createdAt;
    }

    AnalysisResponse detail(List<AnalysisResponse.Measurement> measurements) {
        return new AnalysisResponse(id, exercise, repCount, overallLevel, pain(), measurements,
                new AnalysisResponse.Feedback(feedbackSource, feedbackSummary, feedbackTips), createdAt);
    }

    AnalysisResponse.Item item(List<AnalysisResponse.Issue> issues) {
        return new AnalysisResponse.Item(id, exercise, repCount, overallLevel, issues, pain(), createdAt);
    }

    private AnalysisRequest.Pain pain() {
        return painPart == null ? null : new AnalysisRequest.Pain(painPart, painLevel.intValue(), painTiming);
    }
}
