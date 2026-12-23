package com.samgim.analysis;

import java.math.BigDecimal;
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

    private BigDecimal startShoulderTilt;

    private BigDecimal startPelvisTilt;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<Integer> depths;

    @JdbcTypeCode(SqlTypes.JSON)
    private FeedbackDetail feedbackDetail;

    @Column(length = 50)
    private String feedbackModel;

    @Column(length = 20)
    private String feedbackPromptVersion;

    @Column(nullable = false)
    private Instant createdAt;

    protected Analysis() {}

    Analysis(long userId, AnalysisRequest request, AnalysisRequest.StartTilt startTilt, int repCount, Level level,
             FeedbackService.Generated feedback, Instant createdAt) {
        this.userId = userId;
        exercise = request.exercise();
        analyzerVersion = request.analyzerVersion();
        this.repCount = repCount;
        overallLevel = level;
        feedbackSource = feedback.source();
        feedbackSummary = feedback.summary();
        feedbackTips = feedback.tips();
        feedbackDetail = feedback.detail();
        feedbackModel = feedback.model();
        feedbackPromptVersion = feedback.promptVersion();
        if (startTilt != null) {
            startShoulderTilt = startTilt.shoulder();
            startPelvisTilt = startTilt.pelvis();
        }
        depths = request.depths();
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

    String analyzerVersion() {
        return analyzerVersion;
    }

    AnalysisResponse detail(List<AnalysisResponse.Measurement> measurements, Notices notices, boolean comparable) {
        var startTilt = startShoulderTilt == null
                ? null : new AnalysisRequest.StartTilt(startShoulderTilt, startPelvisTilt);
        var pain = pain();
        return new AnalysisResponse(id, exercise, analyzerVersion, repCount, overallLevel, pain, measurements,
                startTilt, depths, feedback(comparable),
                notices.of(pain == null ? null : pain.level(), startTilt), createdAt);
    }

    AnalysisResponse.Item item(List<AnalysisResponse.Issue> issues) {
        return new AnalysisResponse.Item(id, exercise, analyzerVersion, repCount, overallLevel, issues, pain(),
                createdAt);
    }

    private AnalysisResponse.Feedback feedback(boolean comparable) {
        // 이 기능 이전의 기록은 feedbackDetail이 없다.
        var detail = feedbackDetail == null ? new FeedbackDetail(null, null, null, null) : feedbackDetail;
        AnalysisResponse.Accessory accessory = null;
        if (detail.accessoryCode() != null) {
            var found = AccessoryExercise.valueOf(detail.accessoryCode());
            accessory = new AnalysisResponse.Accessory(found.name(), found.label(), found.how());
        }
        return new AnalysisResponse.Feedback(feedbackSource, feedbackSummary, detail.good(), detail.focus(),
                feedbackTips, comparable ? detail.comparison() : null, accessory);
    }

    private AnalysisRequest.Pain pain() {
        return painPart == null ? null : new AnalysisRequest.Pain(painPart, painLevel.intValue(), painTiming);
    }
}
