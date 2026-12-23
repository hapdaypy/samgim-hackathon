package com.samgim.trainer;

import java.time.Instant;
import java.util.Set;

import com.samgim.common.Exercise;
import com.samgim.user.User;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "trainer_profiles")
class TrainerProfile {
    @Id
    private Long userId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(length = 500)
    private String bio;

    @Column(name = "is_available", nullable = false)
    private boolean available;

    @ElementCollection
    @CollectionTable(name = "trainer_specialties", joinColumns = @JoinColumn(name = "user_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "exercise", nullable = false, length = 20)
    private Set<Exercise> specialties;

    @Column(name = "photo_key", unique = true)
    private String photoKey;

    @Column(length = 60)
    private String certification;

    @Column(name = "call_price")
    private Integer callPrice;

    @Column(name = "feedback_price")
    private Integer feedbackPrice;

    @Column(name = "feedback_answer_limit", nullable = false)
    private int feedbackAnswerLimit;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 20)
    private ApprovalStatus approvalStatus;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @Column(name = "application_code", nullable = false, unique = true, length = 10)
    private String applicationCode;

    @Column(name = "approval_updated_at")
    private Instant approvalUpdatedAt;

    @Column(name = "approval_updated_by")
    private Long approvalUpdatedBy;

    protected TrainerProfile() {}

    ApprovalStatus getApprovalStatus() {
        return approvalStatus;
    }

    String getRejectionReason() {
        return rejectionReason;
    }

    String getApplicationCode() {
        return applicationCode;
    }

    Long getUserId() {
        return userId;
    }

    void requireNotSuspended(Instant now) {
        user.requireNotSuspended(now);
    }

    String getName() {
        return user.getName();
    }

    String getBio() {
        return bio;
    }

    boolean isAvailable() {
        return available;
    }

    void setAvailable(boolean available) {
        this.available = available;
    }

    String getPhotoKey() {
        return photoKey;
    }

    void setPhotoKey(String photoKey) {
        this.photoKey = photoKey;
    }

    String getCertification() {
        return certification;
    }

    Integer getCallPrice() {
        return callPrice;
    }

    Integer getFeedbackPrice() {
        return feedbackPrice;
    }

    int getFeedbackAnswerLimit() {
        return feedbackAnswerLimit;
    }

    void update(TrainerProfileRequest request) {
        bio = request.bio();
        certification = request.certification();
        specialties.clear();
        specialties.addAll(request.specialties());
        callPrice = request.callPrice();
        feedbackPrice = request.feedbackPrice();
        feedbackAnswerLimit = request.feedbackAnswerLimit();
    }
}
