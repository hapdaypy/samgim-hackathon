package com.samgim.chat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.samgim.credit.CreditLedger;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 운영 사유(정지·승인 취소·탈퇴)로 한 사용자의 열린 대화를 끝낸다. */
@Component
public class ThreadTermination {
    private final JdbcClient jdbc;
    private final ThreadRepository threads;
    private final CreditLedger credits;
    private final ApplicationEventPublisher events;

    ThreadTermination(JdbcClient jdbc, ThreadRepository threads, CreditLedger credits,
                      ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.threads = threads;
        this.credits = credits;
        this.events = events;
    }

    /** 탈퇴로 대화를 지우기 전에 부른다. 커밋한 뒤 상대에게 지워졌다고 알린다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void announceRemoval(long userId) {
        jdbc.sql("""
                SELECT id, member_id, trainer_id, status FROM feedback_threads
                WHERE member_id = :userId OR trainer_id = :userId ORDER BY id
                """)
                .param("userId", userId)
                .query((row, number) -> new Removed(row.getLong("id"), row.getLong("member_id"),
                        row.getLong("trainer_id"), ThreadStatus.valueOf(row.getString("status"))))
                .list()
                .forEach(thread -> {
                    boolean byMember = thread.memberId() == userId;
                    events.publishEvent(new ChatNotice.ThreadRemoved(
                            byMember ? thread.trainerId() : thread.memberId(), thread.id()));
                    // 취소·만료된 요청은 요청함에 없다.
                    if (byMember && thread.status() != ThreadStatus.CANCELED
                            && thread.status() != ThreadStatus.EXPIRED) {
                        events.publishEvent(new ChatNotice.Inbox(
                                thread.trainerId(), thread.id(), ChatNotice.Change.REMOVED));
                    }
                });
    }

    /** CallLock과 참여자들의 사용자 행을 잠근 트랜잭션에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endAll(long userId) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // 환불이 여러 지갑을 잠그므로 회원 ID 순서로 끝낸다.
        var ids = jdbc.sql("""
                SELECT id FROM feedback_threads
                WHERE (member_id = :userId OR trainer_id = :userId)
                  AND status IN ('REQUESTED', 'WAITING_ANSWER', 'ANSWERED')
                ORDER BY member_id, id
                """)
                .param("userId", userId)
                .query(Long.class)
                .list();
        for (long id : ids) {
            var thread = threads.findForUpdate(id).orElseThrow();
            boolean byMember = thread.memberId() == userId;
            boolean requested = thread.endByAdmin(byMember, now);
            credits.syncThread(id);
            if (requested) {
                events.publishEvent(new ChatNotice.Inbox(thread.trainerId(), id,
                        byMember ? ChatNotice.Change.REMOVED : ChatNotice.Change.UPDATED));
            }
            events.publishEvent(new ChatNotice.ThreadUpdated(thread.memberId(), id));
            // 회원이 취소된 요청은 트레이너에게 보이지 않는다.
            if (!(requested && byMember)) {
                events.publishEvent(new ChatNotice.ThreadUpdated(thread.trainerId(), id));
            }
        }
    }

    private record Removed(long id, long memberId, long trainerId, ThreadStatus status) {}
}
