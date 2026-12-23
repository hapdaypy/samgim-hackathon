package com.samgim.call;

import com.samgim.user.UserLocks;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 통화 요청·배정·통화의 당사자를 잠근다. CallLock을 잡은 뒤, 대상 행을 잠그기 전에 부른다.
 * 당사자와 대기 중인 배정은 CallLock 안에서만 바뀌므로 잠그기 전에 읽어도 된다.
 */
@Component
class CallUserLocks {
    private final JdbcClient jdbc;
    private final UserLocks users;

    CallUserLocks(JdbcClient jdbc, UserLocks users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    /** 요청의 회원과 지정 트레이너, 응답을 기다리는 트레이너. */
    void request(long requestId) {
        lock("""
                SELECT member_id FROM call_requests WHERE id = :id
                UNION SELECT trainer_id FROM call_requests WHERE id = :id
                UNION SELECT trainer_id FROM call_assignments WHERE call_request_id = :id AND status = 'PENDING'
                """, requestId);
    }

    /** 지정 요청의 수락은 진행 중인 자동 매칭도 취소하므로 그 트레이너까지 함께 잠근다. */
    void accept(long requestId) {
        lock("""
                SELECT member_id FROM call_requests WHERE id = :id
                UNION SELECT trainer_id FROM call_requests WHERE id = :id
                UNION SELECT a.trainer_id FROM call_assignments a
                      JOIN call_requests auto ON auto.id = a.call_request_id
                      JOIN call_requests direct ON direct.member_id = auto.member_id
                      WHERE direct.id = :id AND auto.mode = 'AUTO' AND a.status = 'PENDING'
                """, requestId);
    }

    void assignment(long assignmentId) {
        lock("""
                SELECT r.member_id FROM call_assignments a JOIN call_requests r ON r.id = a.call_request_id
                WHERE a.id = :id
                UNION SELECT trainer_id FROM call_assignments WHERE id = :id
                """, assignmentId);
    }

    void call(long callId) {
        lock("""
                SELECT member_id FROM calls WHERE id = :id
                UNION SELECT trainer_id FROM calls WHERE id = :id
                """, callId);
    }

    private void lock(String sql, long id) {
        users.lock(jdbc.sql(sql).param("id", id).query(Long.class).list().toArray(Long[]::new));
    }
}
