package com.samgim.admin;

import java.util.ArrayList;
import java.util.Arrays;

import com.samgim.call.CallTermination;
import com.samgim.chat.ThreadTermination;
import com.samgim.common.CallLock;
import com.samgim.user.UserLocks;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정지·승인 취소·탈퇴가 함께 쓰는 "진행 중 작업 종료". 한 트랜잭션에서 {@link #lock}을 가장 먼저 부르고,
 * 상태를 확인·변경한 뒤 {@link #end}를 부른다.
 */
@Component
public class ActiveWork {
    /** 끝낼 작업의 상대. CallLock을 잡은 동안에는 바뀌지 않는다. */
    private static final String COUNTERPARTS = """
            SELECT unnest(ARRAY[member_id, trainer_id]) FROM feedback_threads
            WHERE (member_id = :id OR trainer_id = :id) AND status IN ('REQUESTED', 'WAITING_ANSWER', 'ANSWERED')
            UNION
            SELECT unnest(ARRAY[member_id, trainer_id]) FROM calls
            WHERE (member_id = :id OR trainer_id = :id) AND status IN ('CONNECTING', 'IN_PROGRESS')
            UNION
            SELECT unnest(ARRAY[r.member_id, r.trainer_id, a.trainer_id]) FROM call_requests r
            LEFT JOIN call_assignments a ON a.call_request_id = r.id AND a.status = 'PENDING'
            WHERE (r.member_id = :id OR r.trainer_id = :id OR a.trainer_id = :id)
              AND r.status IN ('WAITING', 'TRAINER_READY')
            """;

    private final JdbcClient jdbc;
    private final CallLock callLock;
    private final UserLocks users;
    private final ThreadTermination threads;
    private final CallTermination calls;

    ActiveWork(JdbcClient jdbc, CallLock callLock, UserLocks users, ThreadTermination threads,
               CallTermination calls) {
        this.jdbc = jdbc;
        this.callLock = callLock;
        this.users = users;
        this.threads = threads;
        this.calls = calls;
    }

    /** CallLock을 잡고 대상, 작업의 상대, others의 사용자 행을 ID 순서로 잠근다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(long userId, Long... others) {
        callLock.acquire();
        var ids = new ArrayList<>(jdbc.sql(COUNTERPARTS).param("id", userId).query(Long.class).list());
        ids.add(userId);
        ids.addAll(Arrays.asList(others));
        users.lock(ids.toArray(Long[]::new));
    }

    /**
     * 열린 대화·통화 요청·배정·통화를 끝내고 묶인 크레딧을 정리한다. 트레이너면 통화 받기도 끈다.
     * 상대에게 가는 이벤트는 커밋한 뒤 보낸다. 세션은 지우지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void end(long userId) {
        jdbc.sql("UPDATE trainer_profiles SET is_available = false WHERE user_id = :id")
                .param("id", userId)
                .update();
        threads.endAll(userId);
        calls.endAll(userId);
    }
}
