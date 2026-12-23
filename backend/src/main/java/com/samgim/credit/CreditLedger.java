package com.samgim.credit;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.samgim.common.ApiException;
import jakarta.persistence.EntityManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 크레딧의 모든 상태 전이. 확정과 환불은 HELD인 기록에만 하므로 여러 번 불러도 한 번만 처리한다.
 * 부르는 쪽 트랜잭션에서 사용자와 대화·요청을 잠근 뒤에 부른다. 지갑은 여기서 마지막으로 잠긴다.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class CreditLedger {
    private final JdbcClient jdbc;
    private final EntityManager entities;
    private final ApplicationEventPublisher events;

    CreditLedger(JdbcClient jdbc, EntityManager entities, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.entities = entities;
        this.events = events;
    }

    /** 가격을 정하지 않았거나 회원에게 보여준 값(shown)과 다르면 409. */
    public static void requirePrice(Integer price, int shown) {
        if (price == null) {
            throw conflict("PRICE_NOT_SET", "트레이너가 아직 가격을 정하지 않았습니다.");
        }
        if (price != shown) {
            throw conflict("PRICE_CHANGED", "가격이 바뀌었습니다. 다시 확인해 주세요.");
        }
    }

    public void holdForThread(long memberId, long trainerId, long threadId, int credits) {
        hold(CreditKind.CHAT, memberId, trainerId, threadId, null, credits);
    }

    /** 자동 매칭은 트레이너가 정해지지 않았으므로 trainerId가 null이다. */
    public void holdForCall(long memberId, Long trainerId, long callRequestId, int credits) {
        hold(CreditKind.CALL, memberId, trainerId, null, callRequestId, credits);
    }

    /** 대화에 묶은 크레딧. 없으면 0이다. */
    public int threadCredits(long threadId) {
        return jdbc.sql("SELECT credits FROM credit_entries WHERE thread_id = :threadId")
                .param("threadId", threadId)
                .query(Integer.class)
                .optional()
                .orElse(0);
    }

    /**
     * 대화의 지금 상태에 맞춰 확정하거나 돌려준다. 답변이 있으면 DONE, 답변 없이 끝났으면 REFUNDED다.
     * 대화의 상태를 바꾼 곳은 누구든 이것을 부른다.
     */
    public void syncThread(long threadId) {
        entities.flush();
        jdbc.sql("""
                UPDATE credit_entries e SET status = 'DONE', settled_at = :now
                FROM feedback_threads t
                WHERE e.thread_id = :threadId AND t.id = e.thread_id AND e.status = 'HELD' AND t.answers_used > 0
                RETURNING e.trainer_id
                """)
                .param("now", now())
                .param("threadId", threadId)
                .query(Long.class)
                .optional()
                .ifPresent(this::earningsChanged);
        jdbc.sql("""
                UPDATE credit_entries e SET status = 'REFUNDED', refunded_at = :now
                FROM feedback_threads t
                WHERE e.thread_id = :threadId AND t.id = e.thread_id AND e.status = 'HELD' AND t.answers_used = 0
                  AND t.status IN ('CLOSED', 'DECLINED', 'CANCELED', 'EXPIRED')
                RETURNING e.member_id, e.trainer_id, e.credits, t.status
                """)
                .param("now", now())
                .param("threadId", threadId)
                .query((row, number) -> new Refunded(row.getLong("member_id"),
                        row.getObject("trainer_id", Long.class), row.getInt("credits"), row.getString("status")))
                .optional()
                .ifPresent(refunded -> {
                    giveBack(refunded.memberId(), refunded.credits());
                    // 수락했던 대화만 pending에 들어 있었다.
                    if (refunded.status().equals("CLOSED")) {
                        earningsChanged(refunded.trainerId());
                    }
                });
    }

    /** 트레이너가 채팅을 수락하면 pending이 늘어난다. */
    public void threadAccepted(long threadId) {
        jdbc.sql("SELECT trainer_id FROM credit_entries WHERE thread_id = :threadId AND status = 'HELD'")
                .param("threadId", threadId)
                .query(Long.class)
                .optional()
                .ifPresent(this::earningsChanged);
    }

    /**
     * 통화 요청의 지금 상태에 맞춰 확정하거나 돌려준다. 연결됐으면 DONE, 연결 없이 끝났으면 REFUNDED다.
     * 요청이나 통화의 상태를 바꾼 곳은 누구든 이것을 부른다. payment가 바뀌었으면 true.
     */
    public boolean syncCall(long callRequestId) {
        entities.flush();
        var settled = jdbc.sql("""
                UPDATE credit_entries SET status = 'DONE', settled_at = :now
                WHERE call_request_id = :requestId AND status = 'HELD'
                  AND EXISTS (SELECT 1 FROM calls c
                              WHERE c.call_request_id = :requestId AND c.connected_at IS NOT NULL)
                RETURNING trainer_id
                """)
                .param("now", now())
                .param("requestId", callRequestId)
                .query(Long.class)
                .optional();
        if (settled.isPresent()) {
            earningsChanged(settled.get());
            return true;
        }
        var refunded = jdbc.sql("""
                UPDATE credit_entries e SET status = 'REFUNDED', refunded_at = :now
                FROM call_requests r
                WHERE e.call_request_id = :requestId AND r.id = e.call_request_id AND e.status = 'HELD'
                  AND (r.status IN ('DECLINED', 'CANCELED', 'TIMED_OUT', 'EXPIRED')
                       OR EXISTS (SELECT 1 FROM calls c WHERE c.call_request_id = r.id AND c.status = 'FAILED'
                                                          AND c.connected_at IS NULL))
                RETURNING e.member_id, e.credits
                """)
                .param("now", now())
                .param("requestId", callRequestId)
                .query((row, number) -> new Held(row.getLong("member_id"), row.getInt("credits")))
                .optional();
        refunded.ifPresent(held -> giveBack(held.memberId(), held.credits()));
        return refunded.isPresent();
    }

    /**
     * 자동 매칭을 수락한 트레이너의 가격으로 줄이고 차액을 돌려준다.
     * 무료면 credits는 그대로 두고 전액을 돌려준다.
     */
    public void matched(long callRequestId, long trainerId, int price) {
        var held = jdbc.sql("""
                SELECT member_id, credits FROM credit_entries
                WHERE call_request_id = :requestId AND status = 'HELD' FOR UPDATE
                """)
                .param("requestId", callRequestId)
                .query((row, number) -> new Held(row.getLong("member_id"), row.getInt("credits")))
                .optional();
        if (held.isEmpty()) {
            return;
        }
        boolean free = price == 0;
        jdbc.sql("""
                UPDATE credit_entries
                SET trainer_id = :trainerId, credits = :credits, status = :status, refunded_at = :refundedAt
                WHERE call_request_id = :requestId
                """)
                .param("trainerId", trainerId)
                .param("credits", free ? held.get().credits() : price)
                .param("status", (free ? CreditStatus.REFUNDED : CreditStatus.HELD).name())
                .param("refundedAt", free ? now() : null, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("requestId", callRequestId)
                .update();
        int back = held.get().credits() - price;
        if (back > 0) {
            giveBack(held.get().memberId(), back);
        }
    }

    /** 처음 충전할 때 지갑을 만든다. 부르는 쪽이 회원 행을 잠근다. */
    long charge(long memberId, UUID clientChargeId, int credits) {
        jdbc.sql("INSERT INTO credit_wallets (member_id) VALUES (:memberId) ON CONFLICT DO NOTHING")
                .param("memberId", memberId)
                .update();
        giveBack(memberId, credits);
        return jdbc.sql("""
                INSERT INTO credit_entries (kind, status, credits, member_id, client_charge_id, created_at,
                                            settled_at)
                VALUES ('CHARGE', 'DONE', :credits, :memberId, :clientChargeId, :now, :now)
                RETURNING id
                """)
                .param("credits", credits)
                .param("memberId", memberId)
                .param("clientChargeId", clientChargeId)
                .param("now", now())
                .query(Long.class)
                .single();
    }

    private void hold(CreditKind kind, long memberId, Long trainerId, Long threadId, Long callRequestId,
                      int credits) {
        if (credits == 0) {
            return;
        }
        int taken = jdbc.sql("""
                UPDATE credit_wallets SET balance = balance - :credits
                WHERE member_id = :memberId AND balance >= :credits
                """)
                .param("credits", credits)
                .param("memberId", memberId)
                .update();
        if (taken == 0) {
            throw conflict("NOT_ENOUGH_CREDIT", "크레딧이 모자랍니다.");
        }
        jdbc.sql("""
                INSERT INTO credit_entries (kind, status, credits, member_id, trainer_id, thread_id,
                                            call_request_id, created_at)
                VALUES (:kind, 'HELD', :credits, :memberId, :trainerId, :threadId, :callRequestId, :now)
                """)
                .param("kind", kind.name())
                .param("credits", credits)
                .param("memberId", memberId)
                .param("trainerId", trainerId, java.sql.Types.BIGINT)
                .param("threadId", threadId, java.sql.Types.BIGINT)
                .param("callRequestId", callRequestId, java.sql.Types.BIGINT)
                .param("now", now())
                .update();
        events.publishEvent(new CreditNotice.Balance(memberId));
    }

    private void giveBack(long memberId, int credits) {
        jdbc.sql("UPDATE credit_wallets SET balance = balance + :credits WHERE member_id = :memberId")
                .param("credits", credits)
                .param("memberId", memberId)
                .update();
        events.publishEvent(new CreditNotice.Balance(memberId));
    }

    private void earningsChanged(long trainerId) {
        events.publishEvent(new CreditNotice.Earnings(trainerId));
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    private static OffsetDateTime now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    private record Held(long memberId, int credits) {}

    private record Refunded(long memberId, Long trainerId, int credits, String status) {}
}
