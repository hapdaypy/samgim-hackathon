package com.samgim.chat;

import java.time.Instant;

import com.samgim.common.ApiException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.http.HttpStatus;

@Entity
@Table(name = "feedback_threads")
class FeedbackThread {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private long memberId;

    @Column(nullable = false)
    private long trainerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ThreadStatus status;

    @Column(nullable = false)
    private int answerLimit;

    @Column(nullable = false)
    private int answersUsed;

    private Instant closeRequestedAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private CloseReason closeReason;

    @Column(nullable = false)
    private Instant lastMessageAt;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant closedAt;

    protected FeedbackThread() {}

    FeedbackThread(long memberId, long trainerId, int answerLimit, Instant createdAt) {
        this.memberId = memberId;
        this.trainerId = trainerId;
        this.answerLimit = answerLimit;
        this.status = ThreadStatus.REQUESTED;
        this.createdAt = createdAt;
        this.lastMessageAt = createdAt;
    }

    long id() {
        return id;
    }

    boolean isMember(long userId) {
        return memberId == userId;
    }

    boolean isParty(long userId) {
        return memberId == userId || trainerId == userId;
    }

    /** 담당 트레이너는 거절했거나 회원이 취소한 대화를 볼 수 없다. */
    boolean isParticipant(long userId) {
        return isMember(userId)
                || trainerId == userId && status != ThreadStatus.DECLINED && status != ThreadStatus.CANCELED;
    }

    void accept() {
        requireStatus(status == ThreadStatus.REQUESTED);
        status = ThreadStatus.WAITING_ANSWER;
    }

    void decline(Instant now) {
        requireStatus(status == ThreadStatus.REQUESTED);
        status = ThreadStatus.DECLINED;
        closedAt = now;
    }

    void cancel(Instant now) {
        requireStatus(status == ThreadStatus.REQUESTED);
        status = ThreadStatus.CANCELED;
        closedAt = now;
    }

    /** 이미 제안한 상태라 바뀐 것이 없으면 false. */
    boolean requestClose(Instant now) {
        requireAccepted();
        if (answersUsed == 0) {
            throw conflict("ANSWER_REQUIRED", "답변을 한 번 이상 보낸 뒤 종료를 제안할 수 있습니다.");
        }
        if (closeRequestedAt != null) {
            return false;
        }
        closeRequestedAt = now;
        return true;
    }

    void agreeToClose(Instant now) {
        requireCloseRequest();
        close(CloseReason.MEMBER_AGREED, now);
    }

    void declineToClose() {
        requireCloseRequest();
        closeRequestedAt = null;
    }

    void end(Instant now) {
        requireAccepted();
        close(CloseReason.MEMBER_ENDED, now);
    }

    void requireReviewable() {
        requireStatus(status == ThreadStatus.CLOSED);
        if (answersUsed == 0) {
            throw conflict("ANSWER_REQUIRED", "답변을 받은 대화에만 리뷰를 남길 수 있습니다.");
        }
    }

    void requireMessageFrom(long senderId) {
        if (!status.isOpen()) {
            throw conflict("THREAD_ENDED", "끝난 대화입니다.");
        }
        if (!isMember(senderId) && status == ThreadStatus.REQUESTED) {
            throw conflict("THREAD_NOT_ACCEPTED", "요청을 수락한 뒤 답변할 수 있습니다.");
        }
    }

    void receiveMessage(long senderId, Instant now) {
        requireMessageFrom(senderId);
        lastMessageAt = now;
        closeRequestedAt = null;
        if (isMember(senderId)) {
            if (status != ThreadStatus.REQUESTED) {
                status = ThreadStatus.WAITING_ANSWER;
            }
        } else if (++answersUsed == answerLimit) {
            close(CloseReason.LIMIT_REACHED, now);
        } else {
            status = ThreadStatus.ANSWERED;
        }
    }

    private void close(CloseReason reason, Instant now) {
        status = ThreadStatus.CLOSED;
        closeReason = reason;
        closedAt = now;
        closeRequestedAt = null;
    }

    private void requireCloseRequest() {
        requireAccepted();
        if (closeRequestedAt == null) {
            throw conflict("CLOSE_NOT_REQUESTED", "종료 제안이 없습니다.");
        }
    }

    private void requireAccepted() {
        requireStatus(status == ThreadStatus.WAITING_ANSWER || status == ThreadStatus.ANSWERED);
    }

    private static void requireStatus(boolean allowed) {
        if (!allowed) {
            throw conflict("INVALID_STATE", "지금 상태에서는 할 수 없습니다.");
        }
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
