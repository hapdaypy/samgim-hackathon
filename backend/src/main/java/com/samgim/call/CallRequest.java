package com.samgim.call;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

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

    @Column(name = "client_request_id")
    private UUID clientRequestId;

    /** 회원이 보낸 credits 그대로. 이 기능 전의 요청은 null이다. */
    @Column(name = "requested_credits")
    private Integer requestedCredits;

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
        this.clientRequestId = UUID.fromString(request.clientRequestId());
        this.requestedCredits = request.credits();
    }

    /** 같은 clientRequestId로 다시 보낸 본문이 처음과 같은지 본다. */
    boolean isSameAs(CreateCallRequest request) {
        return mode == request.mode() && Objects.equals(trainerId, request.trainerId())
                && exercise == request.exercise() && Objects.equals(analysisId, request.analysisId())
                && Objects.equals(message, request.message())
                && Objects.equals(requestedCredits, request.credits());
    }

    /** 자동 매칭에서 배정할 수 있는 가장 비싼 가격. */
    int maxPrice() {
        return requestedCredits == null ? 0 : requestedCredits;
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
