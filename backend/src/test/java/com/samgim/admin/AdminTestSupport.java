package com.samgim.admin;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.List;

import com.samgim.support.ApiTestSupport;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

abstract class AdminTestSupport extends ApiTestSupport {
    // 다른 테스트 클래스가 대화와 통화를 지우므로, 그것을 가리키는 신고를 남기지 않는다.
    @org.junit.jupiter.api.AfterEach
    void removeReports() {
        jdbc.update("DELETE FROM reports");
    }

    protected org.springframework.test.web.servlet.ResultActions adminGet(String admin, String path,
                                                                          Object... variables) throws Exception {
        return as(admin, get(PREFIX + path, variables));
    }

    protected org.springframework.test.web.servlet.ResultActions adminPost(String admin, String path, String body,
                                                                           Object... variables) throws Exception {
        return as(admin, json(post(PREFIX + path, variables), body));
    }

    protected long thread(String member, String trainer, String status) {
        return jdbc.queryForObject("""
                INSERT INTO feedback_threads (member_id, trainer_id, status, answer_limit, last_message_at, created_at)
                VALUES (?, ?, ?, 3, now(), now()) RETURNING id
                """, Long.class, userId(member), userId(trainer), status);
    }

    protected long video(String owner, String fileName) {
        return jdbc.queryForObject("""
                INSERT INTO videos (owner_id, storage_key, file_name, content_type, duration_ms, size_bytes, created_at)
                VALUES (?, ?, ?, 'video/mp4', 14200, 10, now()) RETURNING id
                """, Long.class, userId(owner), UUID.randomUUID() + ".mp4", fileName);
    }

    protected long message(long threadId, String sender, String text, Long videoId) {
        return jdbc.queryForObject("""
                INSERT INTO feedback_messages (thread_id, sender_id, client_message_id, text, video_id, created_at)
                VALUES (?, ?, ?, ?, ?, now()) RETURNING id
                """, Long.class, threadId, userId(sender), UUID.randomUUID(), text, videoId);
    }

    /** 끝난 통화. connected가 false면 연결에 실패한 통화다. */
    protected long call(String member, String trainer, boolean connected) {
        long requestId = jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at, ended_at)
                VALUES (?, ?, 'DIRECT', 'ACCEPTED', now(), now(), now()) RETURNING id
                """, Long.class, userId(member), userId(trainer));
        return jdbc.queryForObject("""
                INSERT INTO calls (call_request_id, member_id, trainer_id, status, created_at, connected_at, ended_at)
                VALUES (?, ?, ?, ?, now(), CASE WHEN ? THEN now() END, now()) RETURNING id
                """, Long.class, requestId, userId(member), userId(trainer), connected ? "ENDED" : "FAILED", connected);
    }

    /** 신고당한 사람이 탈퇴해 남은 신고. 탈퇴 코드가 만드는 모양과 같다. */
    protected long withdrawnReport(String reporter, String evidence, Instant withdrawnAt, String emailHash,
                                   String kakaoHash) {
        return jdbc.queryForObject("""
                INSERT INTO reports (reporter_id, target_withdrawn_at, target_name, target_role, target_email_hash,
                                     target_kakao_hash, evidence, reason, status, created_at)
                VALUES (?, ?, '탈퇴코치', 'TRAINER', ?, ?, ?::jsonb, 'ABUSE', 'OPEN', now()) RETURNING id
                """, Long.class, userId(reporter), withdrawnAt.atOffset(ZoneOffset.UTC), emailHash, kakaoHash,
                evidence);
    }

    protected long report(String reporter, String target, long threadId) throws Exception {
        var response = as(reporter, json(post(PREFIX + "/reports"), """
                {"targetUserId": %d, "threadId": %d, "callId": null, "reason": "ABUSE", "description": "욕설"}
                """.formatted(userId(target), threadId)));
        return body(response).get("id").asLong();
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** 두 작업을 같은 순간에 시작해 결과를 돌려준다. */
    protected static <T> List<T> together(Callable<T> first, Callable<T> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return first.call();
            });
            var two = executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
        }
    }
}
