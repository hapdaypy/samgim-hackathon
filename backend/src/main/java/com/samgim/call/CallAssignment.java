package com.samgim.call;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "call_assignments")
class CallAssignment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "call_request_id", nullable = false)
    private long callRequestId;

    @Column(name = "trainer_id", nullable = false)
    private long trainerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AssignmentStatus status;

    @Column(name = "assigned_at", nullable = false)
    private Instant assignedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    /** 배정할 때의 트레이너 가격. */
    @Column(nullable = false)
    private int credits;

    protected CallAssignment() {}

    CallAssignment(long callRequestId, long trainerId, int credits, Instant assignedAt, Instant expiresAt) {
        this.callRequestId = callRequestId;
        this.trainerId = trainerId;
        this.status = AssignmentStatus.PENDING;
        this.assignedAt = assignedAt;
        this.expiresAt = expiresAt;
        this.credits = credits;
    }

    int credits() {
        return credits;
    }

    long id() {
        return id;
    }

    long callRequestId() {
        return callRequestId;
    }

    long trainerId() {
        return trainerId;
    }

    AssignmentStatus status() {
        return status;
    }

    Instant expiresAt() {
        return expiresAt;
    }

    void respond(AssignmentStatus answer, Instant now) {
        status = answer;
        respondedAt = now;
    }

    /** 트레이너가 답하지 않고 끝난 경우다. */
    void close(AssignmentStatus result) {
        status = result;
    }
}
