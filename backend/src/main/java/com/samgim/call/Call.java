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

// CALL은 JPQL의 예약어라 엔티티 이름을 따로 둔다.
@Entity(name = "VideoCall")
@Table(name = "calls")
class Call {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "call_request_id", nullable = false, unique = true)
    private long callRequestId;

    @Column(name = "member_id", nullable = false)
    private long memberId;

    @Column(name = "trainer_id", nullable = false)
    private long trainerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CallStatusValue status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason", length = 20)
    private EndReason endReason;

    @Column(name = "connected_at")
    private Instant connectedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    protected Call() {}

    Call(long callRequestId, long memberId, long trainerId, Instant now) {
        this.callRequestId = callRequestId;
        this.memberId = memberId;
        this.trainerId = trainerId;
        this.status = CallStatusValue.CONNECTING;
        this.createdAt = now;
    }

    long id() {
        return id;
    }

    long callRequestId() {
        return callRequestId;
    }

    long memberId() {
        return memberId;
    }

    long trainerId() {
        return trainerId;
    }

    CallStatusValue status() {
        return status;
    }

    Instant createdAt() {
        return createdAt;
    }

    void connect(Instant now) {
        status = CallStatusValue.IN_PROGRESS;
        connectedAt = now;
    }

    /** 이미 끝난 통화는 바꾸지 않고 false를 돌려준다. */
    boolean end(EndReason reason, Instant now) {
        if (!status.isActive()) {
            return false;
        }
        status = status == CallStatusValue.CONNECTING ? CallStatusValue.FAILED : CallStatusValue.ENDED;
        endReason = reason;
        endedAt = now;
        return true;
    }
}
