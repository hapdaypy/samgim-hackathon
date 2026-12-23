package com.samgim.inbox;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.samgim.common.Cursors;
import com.samgim.realtime.Connections;
import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InboxIntegrationTest extends ApiTestSupport {
    private static final String INBOX = PREFIX + "/trainers/me/requests";
    private static final String MEMBER = "member1@example.com";
    private static final String OTHER = "member2@example.com";
    private static final String TRAINER = "trainer1@example.com";
    private static final String TIME = "2097-01-02T00:00:00Z";

    // 시간 초과 스케줄러가 시험 데이터를 건드리지 않게 기한은 먼 미래로 둔다.
    private static final String LATER = "2099-01-01T00:00:00Z";

    @MockitoBean Connections connections;

    private long member;
    private long other;
    private long trainer;

    @BeforeEach
    void reset() {
        clean();
        member = userId(MEMBER);
        other = userId(OTHER);
        trainer = userId(TRAINER);
        freePrices();
    }

    @AfterEach
    void clean() {
        for (String table : List.of("calls", "call_assignments", "call_requests", "feedback_messages",
                "feedback_threads", "videos", "analysis_measurements", "analyses")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    void mergesKindsInSpecOrder() throws Exception {
        long feedback = thread(MEMBER, "{\"text\":\"봐주세요\"}");
        long direct = direct(member, "WAITING", TIME);
        long assignment = assignment(other, "PENDING", TIME);
        long newer = direct(other, "WAITING", "2097-01-03T00:00:00Z");
        long older = direct(member, "ACCEPTED", "2097-01-01T00:00:00Z");
        long newerSameKind = direct(other, "DECLINED", TIME);
        at(feedback, TIME);

        var items = list(null).get("items");

        assertThat(keys(items)).containsExactly("DIRECT_CALL " + newer, "AUTO_CALL " + assignment,
                "DIRECT_CALL " + newerSameKind, "DIRECT_CALL " + direct, "FEEDBACK " + feedback,
                "DIRECT_CALL " + older);
        var auto = items.get(1);
        assertThat(new ArrayList<>(auto.propertyNames())).containsExactly("kind", "id", "member", "status", "text",
                "analysis", "video", "answerLimit", "callId", "requestedAt", "expiresAt");
        assertThat(auto.get("member").get("name").asString()).isEqualTo("이회원");
        assertThat(auto.get("status").asString()).isEqualTo("NEW");
        assertThat(auto.get("requestedAt").asString()).isEqualTo(TIME);
        assertThat(auto.get("expiresAt").asString()).isEqualTo(LATER);
        // 수락 전 피드백 요청은 7일 뒤에 만료된다.
        assertThat(items.get(4).get("expiresAt").asString()).isEqualTo("2097-01-09T00:00:00Z");
        assertThat(items.get(4).get("answerLimit").asInt()).isPositive();
    }

    @Test
    void paginatesWithSizeOneAcrossTies() throws Exception {
        long feedback = thread(MEMBER, "{\"text\":\"하나\"}");
        long secondFeedback = thread(OTHER, "{\"text\":\"둘\"}");
        long direct = direct(member, "WAITING", TIME);
        long secondDirect = direct(other, "WAITING", TIME);
        long assignment = assignment(member, "ACCEPTED", TIME);
        long secondAssignment = assignment(other, "DECLINED", TIME);
        at(feedback, TIME);
        at(secondFeedback, TIME);

        var seen = new ArrayList<String>();
        String cursor = null;
        do {
            var request = get(INBOX).param("size", "1");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(as(TRAINER, request).andExpect(status().isOk()));
            seen.addAll(keys(page.get("items")));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);

        assertThat(seen).containsExactly("AUTO_CALL " + secondAssignment, "AUTO_CALL " + assignment,
                "DIRECT_CALL " + secondDirect, "DIRECT_CALL " + direct,
                "FEEDBACK " + secondFeedback, "FEEDBACK " + feedback);
        for (String broken : List.of("x", TIME + ",FEEDBACK", TIME + ",OTHER,1", TIME + ",FEEDBACK,0",
                TIME + ",FEEDBACK,01", "2097-01-02T00:00:00.000Z,FEEDBACK,1")) {
            assertError(as(TRAINER, get(INBOX).param("cursor", Cursors.encode(broken))), 400, "INVALID_INPUT");
        }
        assertError(as(TRAINER, get(INBOX).param("size", "0")), 400, "INVALID_INPUT");
        assertError(as(MEMBER, get(INBOX)), 403, "FORBIDDEN");
    }

    @Test
    void filtersByStatus() throws Exception {
        long requested = thread(MEMBER, "{\"text\":\"대기\"}");
        long declinedThread = thread(OTHER, "{\"text\":\"거절\"}");
        jdbc.update("UPDATE feedback_threads SET status = 'DECLINED' WHERE id = ?", declinedThread);
        long waiting = direct(member, "WAITING", TIME);
        long ready = direct(other, "TRAINER_READY", TIME);
        long accepted = direct(member, "ACCEPTED", TIME);
        long declined = direct(member, "DECLINED", TIME);
        long pending = assignment(member, "PENDING", TIME);
        long acceptedAssignment = assignment(other, "ACCEPTED", TIME);
        long declinedAssignment = assignment(member, "DECLINED", TIME);
        long callId = jdbc.queryForObject("""
                INSERT INTO calls (call_request_id, member_id, trainer_id, status, created_at)
                VALUES (?, ?, ?, 'ENDED', now()) RETURNING id
                """, Long.class, accepted, member, trainer);

        assertThat(keys(list("NEW").get("items"))).containsExactlyInAnyOrder(
                "AUTO_CALL " + pending, "DIRECT_CALL " + waiting, "FEEDBACK " + requested);
        var readyItems = list("READY").get("items");
        assertThat(keys(readyItems)).containsExactly("DIRECT_CALL " + ready);
        assertThat(readyItems.get(0).get("expiresAt").asString()).isEqualTo("2098-01-01T00:00:00Z");
        var acceptedItems = list("ACCEPTED").get("items");
        assertThat(keys(acceptedItems)).containsExactly("AUTO_CALL " + acceptedAssignment, "DIRECT_CALL " + accepted);
        assertThat(acceptedItems.get(1).get("callId").asLong()).isEqualTo(callId);
        assertThat(acceptedItems.get(0).get("callId").isNull()).isTrue();
        assertThat(keys(list("DECLINED").get("items"))).containsExactlyInAnyOrder(
                "AUTO_CALL " + declinedAssignment, "DIRECT_CALL " + declined, "FEEDBACK " + declinedThread);

        for (String threadStatus : List.of("WAITING_ANSWER", "ANSWERED", "CLOSED")) {
            jdbc.update("UPDATE feedback_threads SET status = ? WHERE id = ?", threadStatus, requested);
            assertThat(keys(list("ACCEPTED").get("items"))).contains("FEEDBACK " + requested);
        }
        assertError(as(TRAINER, get(INBOX).param("status", "WAITING")), 400, "INVALID_INPUT");
    }

    @Test
    void hidesCanceledExpiredAndTimedOut() throws Exception {
        for (String hidden : List.of("CANCELED", "EXPIRED")) {
            direct(member, hidden, TIME);
        }
        for (String hidden : List.of("CANCELED", "TIMED_OUT")) {
            assignment(member, hidden, TIME);
        }
        long canceled = thread(MEMBER, "{\"text\":\"취소\"}");
        as(MEMBER, post(PREFIX + "/feedback-threads/{id}/cancel", canceled)).andExpect(status().isOk());

        assertThat(list(null).get("items").size()).isZero();
    }

    @Test
    void usesFirstMessageAndFirstAttachments() throws Exception {
        long firstVideo = video("squat.mp4");
        long secondVideo = video("later.mp4");
        long firstAnalysis = analysis();
        long secondAnalysis = analysis();
        long threadId = thread(MEMBER, "{\"videoId\":%d}".formatted(firstVideo));
        send(threadId, "{\"text\":\"나중 글\",\"analysisId\":%d}".formatted(firstAnalysis));
        send(threadId, "{\"videoId\":%d,\"analysisId\":%d}".formatted(secondVideo, secondAnalysis));

        var item = list(null).get("items").get(0);

        assertThat(item.get("text").isNull()).isTrue();
        assertThat(item.get("video").toString())
                .isEqualTo("{\"id\":%d,\"fileName\":\"squat.mp4\"}".formatted(firstVideo));
        assertThat(item.get("analysis").get("id").asLong()).isEqualTo(firstAnalysis);
        assertThat(item.get("status").asString()).isEqualTo("NEW");
    }

    private JsonNode list(String filter) throws Exception {
        var request = get(INBOX);
        if (filter != null) {
            request.param("status", filter);
        }
        return body(as(TRAINER, request).andExpect(status().isOk()));
    }

    private static List<String> keys(JsonNode items) {
        var keys = new ArrayList<String>();
        items.forEach(item -> keys.add(item.get("kind").asString() + " " + item.get("id").asLong()));
        return keys;
    }

    private long thread(String email, String content) throws Exception {
        String body = "{\"trainerId\":%d,\"credits\":0,\"clientMessageId\":\"%s\",%s"
                .formatted(trainer, UUID.randomUUID(), content.substring(1));
        return body(as(email, json(post(PREFIX + "/feedback-threads"), body)).andExpect(status().isCreated()))
                .get("thread").get("id").asLong();
    }

    private void send(long threadId, String content) throws Exception {
        String body = "{\"clientMessageId\":\"%s\",%s".formatted(UUID.randomUUID(), content.substring(1));
        as(MEMBER, json(post(PREFIX + "/feedback-threads/{id}/messages", threadId), body))
                .andExpect(status().isCreated());
    }

    private void at(long threadId, String time) {
        jdbc.update("UPDATE feedback_threads SET created_at = ?::timestamptz WHERE id = ?", time, threadId);
    }

    private long direct(long memberId, String status, String requestedAt) {
        // 진행 중인 요청은 회원과 트레이너의 쌍마다 하나뿐이다.
        return jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at,
                                           ready_expires_at)
                VALUES (?, ?, 'DIRECT', ?, ?::timestamptz, ?::timestamptz, '2098-01-01T00:00:00Z') RETURNING id
                """, Long.class, memberId, trainer, status, requestedAt, LATER);
    }

    private long assignment(long memberId, String status, String assignedAt) {
        long request = jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, mode, status, requested_at, expires_at)
                VALUES (?, 'AUTO', 'TIMED_OUT', ?::timestamptz, ?::timestamptz) RETURNING id
                """, Long.class, memberId, assignedAt, LATER);
        return jdbc.queryForObject("""
                INSERT INTO call_assignments (call_request_id, trainer_id, status, assigned_at, expires_at)
                VALUES (?, ?, ?, ?::timestamptz, ?::timestamptz) RETURNING id
                """, Long.class, request, trainer, status, assignedAt, LATER);
    }

    private long video(String fileName) {
        return jdbc.queryForObject("""
                INSERT INTO videos (owner_id, storage_key, file_name, content_type, duration_ms, size_bytes, created_at)
                VALUES (?, ?, ?, 'video/mp4', 1000, 1, now()) RETURNING id
                """, Long.class, member, UUID.randomUUID().toString(), fileName);
    }

    private long analysis() {
        return jdbc.queryForObject("""
                INSERT INTO analyses (user_id, exercise, rep_count, analyzer_version, overall_level, feedback_source,
                                      feedback_summary, feedback_tips, created_at)
                VALUES (?, 'SQUAT', 3, '1', 'SLIGHT', 'TEMPLATE', '요약', '[]', now())
                RETURNING id
                """, Long.class, member);
    }
}
