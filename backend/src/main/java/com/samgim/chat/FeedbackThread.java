package com.samgim.chat;

import java.time.Instant;

import com.samgim.common.ApiException;
import com.samgim.inbox.InboxReader;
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

    long memberId() {
        return memberId;
    }

    long trainerId() {
        return trainerId;
    }

    boolean isMember(long userId) {
        return memberId == userId;
    }

    boolean isParty(long userId) {
        return memberId == userId || trainerId == userId;
    }

    boolean isParticipant(long userId) {
        return isMember(userId) || trainerId == userId && !status.isHiddenFromTrainer();
    }

    void accept(Instant now) {
        requireStatus(status == ThreadStatus.REQUESTED && !isOverdue(now));
        status = ThreadStatus.WAITING_ANSWER;
    }

    /** 수락 전에 기한이 지났으면 만료하고 true를 돌려준다. */
    boolean expire(Instant now) {
        if (status != ThreadStatus.REQUESTED || !isOverdue(now)) {
            return false;
        }
        status = ThreadStatus.EXPIRED;
        closedAt = now;
        return true;
    }

    private boolean isOverdue(Instant now) {
        return !now.isBefore(createdAt.plus(InboxReader.FEEDBACK_REQUEST_LIFETIME));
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

    /** 열린 대화를 운영 사유로 끝낸다. 수락 전이었으면 true. */
    boolean endByAdmin(boolean byMember, Instant now) {
        if (status == ThreadStatus.REQUESTED) {
            status = byMember ? ThreadStatus.CANCELED : ThreadStatus.DECLINED;
            closedAt = now;
            return true;
        }
        requireAccepted();
        close(CloseReason.ADMIN_ENDED, now);
        return false;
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
