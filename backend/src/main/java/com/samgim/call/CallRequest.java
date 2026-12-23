package com.samgim.call;

import java.time.Duration;
import java.time.Instant;

import com.samgim.common.Exercise;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "call_requests")
class CallRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private long memberId;

    @Column(name = "trainer_id")
    private Long trainerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CallMode mode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CallRequestStatus status;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Exercise exercise;

    @Column(length = 500)
    private String message;

    @Column(name = "analysis_id")
    private Long analysisId;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "ready_expires_at")
    private Instant readyExpiresAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    protected CallRequest() {}

    CallRequest(long memberId, CreateCallRequest request, Instant now, Duration lifetime) {
        this.memberId = memberId;
        this.trainerId = request.trainerId();
        this.mode = request.mode();
        this.status = CallRequestStatus.WAITING;
        this.exercise = request.exercise();
        this.message = request.message();
        this.analysisId = request.analysisId();
        this.requestedAt = now;
        this.expiresAt = now.plus(lifetime);
    }

    long id() {
        return id;
    }

    long memberId() {
        return memberId;
    }

    /** 코치 지정 요청에만 값이 있다. */
    Long trainerId() {
        return trainerId;
    }

    boolean isDirect() {
        return mode == CallMode.DIRECT;
    }

    boolean isFor(long userId) {
        return trainerId != null && trainerId == userId;
    }

    CallRequestStatus status() {
        return status;
    }

    Exercise exercise() {
        return exercise;
    }

    Instant expiresAt() {
        return expiresAt;
    }

    Instant readyExpiresAt() {
        return readyExpiresAt;
    }

    void ready(Instant now, Duration timeout) {
        status = CallRequestStatus.TRAINER_READY;
        readyAt = now;
        readyExpiresAt = now.plus(timeout);
    }

    void waitAgain() {
        status = CallRequestStatus.WAITING;
    }

    void finish(CallRequestStatus result, Instant now) {
        status = result;
        endedAt = now;
    }
}
