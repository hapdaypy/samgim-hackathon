package com.samgim.call;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 계획 4의 6절 표를 행마다 실제 WebSocket으로 확인한다. 상태 알림(TRAINER_STATUS_CHANGED)은 따로 확인한다. */
class RealtimeEventsIntegrationTest extends RealtimeTestSupport {
    private static final String REQUESTS = PREFIX + "/call-requests";
    private static final String ASSIGNMENTS = PREFIX + "/call-assignments";
    private static final String THREADS = PREFIX + "/feedback-threads";
    private static final String MEMBER = "member1@example.com";
    private static final String OTHER_MEMBER = "member2@example.com";
    private static final String FIRST = "trainer1@example.com";
    private static final String SECOND = "trainer2@example.com";

    private static final String CREATED = "REQUEST_CREATED";
    private static final String UPDATED = "REQUEST_UPDATED";
    private static final String REMOVED = "REQUEST_REMOVED";
    private static final String MINE = "CALL_REQUEST_UPDATED";
    private static final String THREAD = "THREAD_UPDATED";
    private static final String MESSAGE = "MESSAGE_CREATED";
    private static final List<String> TYPES = List.of(CREATED, UPDATED, REMOVED, MINE, THREAD, MESSAGE);

    @Autowired TransactionTemplate transaction;

    private final Map<String, RealtimeClient> clients = new LinkedHashMap<>();

    @BeforeEach
    void connectEveryone() {
        cleanData();
        freePrices();
        jdbc.update("UPDATE trainer_profiles SET is_available = true");
        clients.clear();
        for (String email : List.of(MEMBER, OTHER_MEMBER, FIRST, SECOND)) {
            clients.put(email, connect(email));
        }
    }

    @AfterEach
    void cleanData() {
        for (String table : List.of("calls", "call_assignments", "call_requests", "feedback_messages",
                "feedback_threads", "videos", "analysis_measurements", "analyses")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("UPDATE trainer_profiles SET is_available = (user_id <> ?)", userId(SECOND));
    }

    @Test
    void autoRequestEventsFollowCreationDeclineAndAcceptance() throws Exception {
        long id = createAuto();
        long firstAssignment = pending(FIRST);
        assertItem(received(FIRST, CREATED).get(CREATED), "AUTO_CALL", firstAssignment, "NEW");
        assertRequest(received(MEMBER, MINE).get(MINE), id, "WAITING");
        assertQuiet(SECOND, OTHER_MEMBER);

        ok(FIRST, post(ASSIGNMENTS + "/{id}/decline", firstAssignment));
        long secondAssignment = pending(SECOND);
        assertItem(received(FIRST, UPDATED).get(UPDATED), "AUTO_CALL", firstAssignment, "DECLINED");
        assertItem(received(SECOND, CREATED).get(CREATED), "AUTO_CALL", secondAssignment, "NEW");
        assertRequest(received(MEMBER, MINE).get(MINE), id, "WAITING");
        assertQuiet(OTHER_MEMBER);

        ok(SECOND, post(ASSIGNMENTS + "/{id}/accept", secondAssignment));
        assertItem(received(SECOND, UPDATED).get(UPDATED), "AUTO_CALL", secondAssignment, "ACCEPTED");
        assertRequest(received(MEMBER, MINE).get(MINE), id, "ACCEPTED");
        assertQuiet(FIRST, OTHER_MEMBER);
    }

    @Test
    void assignmentTimeoutRemovesTheOldItemAndCreatesTheNext() throws Exception {
        long id = createAuto();
        long firstAssignment = pending(FIRST);
        received(FIRST, CREATED);
        received(MEMBER, MINE);

        past("call_assignments", "expires_at", firstAssignment);

        assertRemoved(received(FIRST, REMOVED).get(REMOVED), "AUTO_CALL", firstAssignment);
        assertItem(received(SECOND, CREATED).get(CREATED), "AUTO_CALL", pending(SECOND), "NEW");
        assertRequest(received(MEMBER, MINE).get(MINE), id, "WAITING");
        assertQuiet(OTHER_MEMBER);
    }

    @Test
    void cancelingAnAutoRequestRemovesTheAssignment() throws Exception {
        long id = createAuto();
        long assignment = pending(FIRST);
        received(FIRST, CREATED);
        received(MEMBER, MINE);

        ok(MEMBER, post(REQUESTS + "/{id}/cancel", id));

        assertRemoved(received(FIRST, REMOVED).get(REMOVED), "AUTO_CALL", assignment);
        assertRequest(received(MEMBER, MINE).get(MINE), id, "CANCELED");
        assertQuiet(SECOND, OTHER_MEMBER);
    }

    @Test
    void directRequestEventsFollowReadyTimeoutAcceptAndDecline() throws Exception {
        long id = createDirect();
        assertItem(received(FIRST, CREATED).get(CREATED), "DIRECT_CALL", id, "NEW");
        assertRequest(received(MEMBER, MINE).get(MINE), id, "WAITING");
        assertQuiet(SECOND, OTHER_MEMBER);

        ok(FIRST, post(REQUESTS + "/{id}/ready", id));
        assertDirectUpdate(id, "READY", "TRAINER_READY");

        past("call_requests", "ready_expires_at", id);
        assertDirectUpdate(id, "NEW", "WAITING");

        ok(FIRST, post(REQUESTS + "/{id}/ready", id));
        assertDirectUpdate(id, "READY", "TRAINER_READY");

        ok(MEMBER, post(REQUESTS + "/{id}/accept", id));
        assertDirectUpdate(id, "ACCEPTED", "ACCEPTED");

        jdbc.update("DELETE FROM calls");
        long declined = createDirect();
        received(FIRST, CREATED);
        received(MEMBER, MINE);
        ok(FIRST, post(REQUESTS + "/{id}/decline", declined));
        assertDirectUpdate(declined, "DECLINED", "DECLINED");
    }

    @Test
    void cancelingAndExpiringDirectRequestsRemovesTheItem() throws Exception {
        long canceled = createDirect();
        received(FIRST, CREATED);
        received(MEMBER, MINE);
        ok(MEMBER, post(REQUESTS + "/{id}/cancel", canceled));
        assertDirectRemoval(canceled, "CANCELED");

        long waiting = createDirect();
        received(FIRST, CREATED);
        received(MEMBER, MINE);
        past("call_requests", "expires_at", waiting);
        assertDirectRemoval(waiting, "EXPIRED");

        long ready = createDirect();
        received(FIRST, CREATED);
        received(MEMBER, MINE);
        ok(FIRST, post(REQUESTS + "/{id}/ready", ready));
        assertDirectUpdate(ready, "READY", "TRAINER_READY");
        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 second', "
                + "ready_expires_at = now() - interval '1 second' WHERE id = ?", ready);
        assertDirectRemoval(ready, "EXPIRED");
    }

    @Test
    void feedbackRequestAndMessagesBeforeAcceptance() throws Exception {
        long videoId = uploadVideo();
        long id = createThread(message("첫 질문").put("videoId", videoId));
        var item = received(FIRST, CREATED).get(CREATED);
        assertItem(item, "FEEDBACK", id, "NEW");
        assertThat(item.get("video").get("id").asLong()).isEqualTo(videoId);
        assertThat(received(MEMBER, THREAD).get(THREAD)).isEqualTo(thread(MEMBER, id));
        assertQuiet(SECOND, OTHER_MEMBER);

        var body = message("덧붙이는 질문");
        var sent = ok(MEMBER, json(post(THREADS + "/{id}/messages", id), body.toString()));
        var trainer = received(FIRST, UPDATED, THREAD, MESSAGE);
        assertItem(trainer.get(UPDATED), "FEEDBACK", id, "NEW");
        assertThat(trainer.get(THREAD)).isEqualTo(thread(FIRST, id));
        assertMessage(trainer.get(MESSAGE), id, sent.get("message"));
        assertThat(received(MEMBER, THREAD).get(THREAD)).isEqualTo(thread(MEMBER, id));
        assertQuiet(SECOND, OTHER_MEMBER);

        // 재전송은 바뀐 것이 없다.
        ok(MEMBER, json(post(THREADS + "/{id}/messages", id), body.toString()));
        assertQuiet(MEMBER, FIRST, SECOND, OTHER_MEMBER);
    }

    @Test
    void repeatingTheFirstQuestionSendsNothing() throws Exception {
        var body = message("질문").put("trainerId", userId(FIRST));
        ok(MEMBER, json(post(THREADS), withCredits(body).toString()));
        received(FIRST, CREATED);
        received(MEMBER, THREAD);

        ok(MEMBER, json(post(THREADS), withCredits(body).toString()));

        assertQuiet(MEMBER, FIRST, SECOND, OTHER_MEMBER);
    }

    @Test
    void acceptDeclineAndCancelEvents() throws Exception {
        long accepted = requestedThread();
        ok(FIRST, post(THREADS + "/{id}/accept", accepted));
        var trainer = received(FIRST, UPDATED, THREAD);
        assertItem(trainer.get(UPDATED), "FEEDBACK", accepted, "ACCEPTED");
        assertThat(trainer.get(THREAD)).isEqualTo(thread(FIRST, accepted));
        assertThat(received(MEMBER, THREAD).get(THREAD)).isEqualTo(thread(MEMBER, accepted));
        assertQuiet(SECOND, OTHER_MEMBER);
        ok(MEMBER, post(THREADS + "/{id}/close", accepted));
        received(FIRST, THREAD);
        received(MEMBER, THREAD);

        long declined = requestedThread();
        ok(FIRST, post(THREADS + "/{id}/decline", declined));
        assertItem(received(FIRST, UPDATED).get(UPDATED), "FEEDBACK", declined, "DECLINED");
        assertThat(received(MEMBER, THREAD).get(THREAD).get("status").asString()).isEqualTo("DECLINED");
        assertQuiet(SECOND, OTHER_MEMBER);

        long canceled = requestedThread();
        ok(MEMBER, post(THREADS + "/{id}/cancel", canceled));
        assertRemoved(received(FIRST, REMOVED).get(REMOVED), "FEEDBACK", canceled);
        assertThat(received(MEMBER, THREAD).get(THREAD).get("status").asString()).isEqualTo("CANCELED");
        assertQuiet(SECOND, OTHER_MEMBER);
    }

    @Test
    void messagesAfterAcceptanceGoToTheOtherSide() throws Exception {
        jdbc.update("UPDATE trainer_profiles SET feedback_answer_limit = 1 WHERE user_id = ?", userId(FIRST));
        try {
            long id = acceptedThread();

            var question = ok(MEMBER, json(post(THREADS + "/{id}/messages", id), message("추가 질문").toString()));
            var trainer = received(FIRST, THREAD, MESSAGE);
            assertThat(trainer.get(THREAD)).isEqualTo(thread(FIRST, id));
            assertMessage(trainer.get(MESSAGE), id, question.get("message"));
            assertThat(received(MEMBER, THREAD).get(THREAD)).isEqualTo(thread(MEMBER, id));
            assertQuiet(SECOND, OTHER_MEMBER);

            var answer = ok(FIRST, json(post(THREADS + "/{id}/messages", id), message("답변").toString()));
            var member = received(MEMBER, THREAD, MESSAGE);
            assertThat(member.get(THREAD).get("status").asString()).isEqualTo("CLOSED");
            assertMessage(member.get(MESSAGE), id, answer.get("message"));
            assertThat(received(FIRST, THREAD).get(THREAD)).isEqualTo(thread(FIRST, id));
            assertQuiet(SECOND, OTHER_MEMBER);
        } finally {
            jdbc.update("UPDATE trainer_profiles SET feedback_answer_limit = 3 WHERE user_id = ?", userId(FIRST));
        }
    }

    @Test
    void attachmentsAfterAcceptanceUpdateTheInboxItem() throws Exception {
        long id = acceptedThread();

        long videoId = uploadVideo();
        var withVideo = message("영상입니다.").put("videoId", videoId);
        var item = assertAttachmentEvents(id, withVideo);
        assertThat(item.get("video").get("id").asLong()).isEqualTo(videoId);

        long analysisId = createAnalysis();
        item = assertAttachmentEvents(id, message("측정 결과입니다.").put("analysisId", analysisId));
        assertThat(item.get("analysis").get("id").asLong()).isEqualTo(analysisId);

        ok(MEMBER, json(post(THREADS + "/{id}/messages", id), withVideo.toString()));
        assertQuiet(MEMBER, FIRST, SECOND, OTHER_MEMBER);
    }

    @Test
    void closingEventsGoToBothSides() throws Exception {
        long id = acceptedThread();
        ok(FIRST, json(post(THREADS + "/{id}/messages", id), message("답변").toString()));
        received(FIRST, THREAD);
        received(MEMBER, THREAD, MESSAGE);

        ok(FIRST, post(THREADS + "/{id}/close-request", id));
        assertThreadForBoth(id);
        ok(FIRST, post(THREADS + "/{id}/close-request", id));
        assertQuiet(MEMBER, FIRST, SECOND, OTHER_MEMBER);

        ok(MEMBER, post(THREADS + "/{id}/close-request/decline", id));
        assertThreadForBoth(id);

        ok(FIRST, post(THREADS + "/{id}/close-request", id));
        assertThreadForBoth(id);
        ok(MEMBER, post(THREADS + "/{id}/close-request/accept", id));
        assertThreadForBoth(id);

        long ended = acceptedThread();
        ok(MEMBER, post(THREADS + "/{id}/close", ended));
        assertThreadForBoth(ended);
    }

    @Test
    void canceledThreadIsNotPushedToTheTrainerEvenIfQueuedEarlier() throws Exception {
        long id = requestedThread();
        var release = new CountDownLatch(1);
        executor.execute(() -> awaitQuietly(release));
        try {
            ok(MEMBER, json(post(THREADS + "/{id}/messages", id), message("취소 직전 질문").toString()));
            ok(MEMBER, post(THREADS + "/{id}/cancel", id));
        } finally {
            release.countDown();
        }

        // 밀린 REQUEST_UPDATED는 항목이 없어 REQUEST_REMOVED로 바뀌고, 취소의 것까지 두 번 온다.
        var trainer = clients.get(FIRST);
        assertRemoved(trainer.await(REMOVED), "FEEDBACK", id);
        assertRemoved(trainer.await(REMOVED), "FEEDBACK", id);
        assertQuiet(FIRST);
    }

    @Test
    void rolledBackChangesSendNothing() throws Exception {
        long requested = requestedThread();

        rolledBack(MEMBER, json(post(THREADS), withCredits(message("질문")).put("trainerId", userId(SECOND)).toString()));
        rolledBack(MEMBER, json(post(THREADS + "/{id}/messages", requested), message("추가").toString()));
        rolledBack(FIRST, post(THREADS + "/{id}/accept", requested));
        rolledBack(MEMBER, post(THREADS + "/{id}/cancel", requested));
        rolledBack(MEMBER, json(post(REQUESTS), callBody("{\"mode\":\"AUTO\"}")));
        rolledBack(MEMBER, json(post(REQUESTS), callBody(direct())));

        assertQuiet(MEMBER, FIRST, SECOND, OTHER_MEMBER);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM call_requests", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feedback_messages", Integer.class)).isEqualTo(1);
    }

    /** 그 종류들이 올 때까지 기다리고, 그 밖의 알림은 없는지 확인한다. */
    private Map<String, JsonNode> received(String email, String... types) {
        var client = clients.get(email);
        var found = new LinkedHashMap<String, JsonNode>();
        for (String type : types) {
            found.put(type, client.await(type));
        }
        assertQuiet(email);
        return found;
    }

    private void assertQuiet(String... emails) {
        for (String email : emails) {
            for (String type : TYPES) {
                assertNothingSent(clients.get(email), email, type);
            }
        }
    }

    private void assertDirectUpdate(long id, String itemStatus, String requestStatus) {
        assertItem(received(FIRST, UPDATED).get(UPDATED), "DIRECT_CALL", id, itemStatus);
        assertRequest(received(MEMBER, MINE).get(MINE), id, requestStatus);
        assertQuiet(SECOND, OTHER_MEMBER);
    }

    private void assertDirectRemoval(long id, String requestStatus) {
        assertRemoved(received(FIRST, REMOVED).get(REMOVED), "DIRECT_CALL", id);
        assertRequest(received(MEMBER, MINE).get(MINE), id, requestStatus);
        assertQuiet(FIRST, SECOND, OTHER_MEMBER);
    }

    private void assertThreadForBoth(long id) throws Exception {
        assertThat(received(FIRST, THREAD).get(THREAD)).isEqualTo(thread(FIRST, id));
        assertThat(received(MEMBER, THREAD).get(THREAD)).isEqualTo(thread(MEMBER, id));
        assertQuiet(SECOND, OTHER_MEMBER);
    }

    /** 수락한 대화에 첨부가 있는 메시지를 보내고, 트레이너가 받은 요청함 항목을 돌려준다. */
    private JsonNode assertAttachmentEvents(long id, ObjectNode body) throws Exception {
        var sent = ok(MEMBER, json(post(THREADS + "/{id}/messages", id), body.toString()));
        var trainer = received(FIRST, UPDATED, THREAD, MESSAGE);
        assertItem(trainer.get(UPDATED), "FEEDBACK", id, "ACCEPTED");
        assertMessage(trainer.get(MESSAGE), id, sent.get("message"));
        received(MEMBER, THREAD);
        assertQuiet(SECOND, OTHER_MEMBER);
        return trainer.get(UPDATED);
    }

    private static void assertItem(JsonNode item, String kind, long id, String status) {
        assertThat(item.get("kind").asString()).isEqualTo(kind);
        assertThat(item.get("id").asLong()).isEqualTo(id);
        assertThat(item.get("status").asString()).isEqualTo(status);
    }

    private void assertRemoved(JsonNode data, String kind, long id) {
        assertThat(data).isEqualTo(mapper.readTree("{\"kind\":\"" + kind + "\",\"id\":" + id + "}"));
    }

    private static void assertRequest(JsonNode request, long id, String status) {
        assertThat(request.get("id").asLong()).isEqualTo(id);
        assertThat(request.get("status").asString()).isEqualTo(status);
    }

    private static void assertMessage(JsonNode data, long threadId, JsonNode message) {
        assertThat(data.get("threadId").asLong()).isEqualTo(threadId);
        assertThat(unsigned(data.get("message"))).isEqualTo(unsigned(message));
    }

    /** 영상 주소의 서명은 읽을 때마다 새로 만들어 만료 시각이 다를 수 있다. */
    private static JsonNode unsigned(JsonNode message) {
        var copy = (ObjectNode) message.deepCopy();
        if (copy.get("video") instanceof ObjectNode video) {
            assertThat(video.remove("url")).isNotNull();
            assertThat(video.remove("urlExpiresAt")).isNotNull();
        }
        return copy;
    }

    private long createAuto() throws Exception {
        return ok(MEMBER, json(post(REQUESTS), callBody("{\"mode\":\"AUTO\"}"))).get("id").asLong();
    }

    private long createDirect() throws Exception {
        return ok(MEMBER, json(post(REQUESTS), callBody(direct()))).get("id").asLong();
    }

    private String direct() {
        return "{\"mode\":\"DIRECT\",\"trainerId\":" + userId(FIRST) + "}";
    }

    private long createThread(ObjectNode body) throws Exception {
        body.put("trainerId", userId(FIRST));
        return ok(MEMBER, json(post(THREADS), withCredits(body).toString())).get("thread").get("id").asLong();
    }

    private long requestedThread() throws Exception {
        long id = createThread(message("질문"));
        received(FIRST, CREATED);
        received(MEMBER, THREAD);
        return id;
    }

    private long acceptedThread() throws Exception {
        long id = requestedThread();
        ok(FIRST, post(THREADS + "/{id}/accept", id));
        received(FIRST, UPDATED, THREAD);
        received(MEMBER, THREAD);
        return id;
    }

    private ObjectNode message(String text) {
        return mapper.createObjectNode().put("clientMessageId", UUID.randomUUID().toString()).put("text", text);
    }

    private JsonNode thread(String email, long id) throws Exception {
        return ok(email, get(THREADS + "/{id}", id));
    }

    private long uploadVideo() throws Exception {
        byte[] mp4 = "\0\0\0\u0018ftypisom\0\0\2\0isommp41....video-data".getBytes(StandardCharsets.ISO_8859_1);
        var request = multipart(PREFIX + "/videos").file(new MockMultipartFile("file", "squat.mp4", null, mp4))
                .param("durationMs", "14200");
        return ok(MEMBER, request).get("id").asLong();
    }

    private long createAnalysis() throws Exception {
        try (var example = getClass().getResourceAsStream("/analysis/squat-request.json")) {
            var content = new String(example.readAllBytes(), StandardCharsets.UTF_8);
            return ok(MEMBER, json(post(PREFIX + "/analyses"), content)).get("id").asLong();
        }
    }

    private JsonNode ok(String email, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        var response = as(email, request);
        var result = response.andReturn().getResponse();
        assertThat(result.getStatus()).as(result.getContentAsString()).isBetween(200, 201);
        return body(response);
    }

    /** 요청은 성공하지만 바깥 트랜잭션이 되돌려진다. MockMvc는 부른 스레드에서 실행한다. */
    private void rolledBack(String email, AbstractMockHttpServletRequestBuilder<?> request) {
        transaction.executeWithoutResult(status -> {
            try {
                ok(email, request);
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
            status.setRollbackOnly();
        });
    }

    private long pending(String email) {
        return jdbc.queryForObject("SELECT id FROM call_assignments WHERE status = 'PENDING' AND trainer_id = ?",
                Long.class, userId(email));
    }

    private void past(String table, String column, long id) {
        jdbc.update("UPDATE " + table + " SET " + column + " = now() - interval '1 second' WHERE id = ?", id);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
