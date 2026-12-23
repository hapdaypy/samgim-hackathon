package com.samgim.audit;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 감사 테스트의 요청 만들기와 로그인을 모은다. 요청 형식이나 로그인 방식이 바뀌면 여기만 고친다. */
abstract class AuditSupport extends RealtimeTestSupport {
    static final String MEMBER = "member1@example.com";
    static final String OTHER_MEMBER = "member2@example.com";
    static final String TRAINER = "trainer1@example.com";
    static final String SECOND_TRAINER = "trainer2@example.com";
    static final String THIRD_TRAINER = "trainer3@example.com";
    static final String THREADS = PREFIX + "/feedback-threads";
    static final String REQUESTS = PREFIX + "/call-requests";
    static final String ASSIGNMENTS = PREFIX + "/call-assignments";
    static final String CALLS = PREFIX + "/calls";

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        for (String table : List.of("credit_entries", "credit_wallets", "reviews", "calls", "call_assignments", "call_requests", "feedback_messages",
                "feedback_threads", "videos", "analysis_measurements", "analyses")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("""
                UPDATE trainer_profiles SET photo_key = NULL, certification = NULL, call_price = 0,
                    feedback_price = 0, feedback_answer_limit = 3, is_available = (user_id <> ?)
                """, userId(SECOND_TRAINER));
    }

    // 로그인

    ResultActions api(String email, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return as(email, request);
    }

    RealtimeClient socket(String email) {
        return connect(email);
    }

    ResultActions login(Object email, Object password) throws Exception {
        var body = mapper.createObjectNode();
        body.set("email", mapper.valueToTree(email));
        body.set("password", mapper.valueToTree(password));
        body.put("role", String.valueOf(email).startsWith("trainer") ? "TRAINER" : "MEMBER");
        return perform(json(post(PREFIX + "/auth/login"), body.toString()));
    }

    // 피드백 채팅

    ObjectNode message(String text) {
        return mapper.createObjectNode().put("clientMessageId", UUID.randomUUID().toString()).put("text", text);
    }

    ResultActions createThread(String member, String trainer, ObjectNode body) throws Exception {
        body.put("trainerId", userId(trainer)).put("credits", 0);
        return api(member, json(post(THREADS), body.toString()));
    }

    long thread(String member, String trainer) throws Exception {
        return body(createThread(member, trainer, message("질문")).andExpect(status().isCreated()))
                .get("thread").get("id").asLong();
    }

    long acceptedThread() throws Exception {
        long id = thread(MEMBER, TRAINER);
        threadAction(TRAINER, id, "accept").andExpect(status().isOk());
        return id;
    }

    ResultActions send(String email, long threadId, ObjectNode body) throws Exception {
        return api(email, json(post(THREADS + "/{id}/messages", threadId), body.toString()));
    }

    ResultActions threadAction(String email, long threadId, String action) throws Exception {
        return api(email, post(THREADS + "/{id}/" + action, threadId));
    }

    long video(String member) throws Exception {
        byte[] mp4 = "\0\0\0\u0018ftypisom\0\0\2\0isommp41....video-data".getBytes(StandardCharsets.ISO_8859_1);
        var request = multipart(PREFIX + "/videos").file(new MockMultipartFile("file", "a.mp4", null, mp4))
                .param("durationMs", "1000");
        return body(api(member, request).andExpect(status().isCreated())).get("id").asLong();
    }

    // 통화

    ObjectNode auto() {
        return callRequestBody("AUTO");
    }

    ObjectNode direct(String trainer) {
        return callRequestBody("DIRECT").put("trainerId", userId(trainer));
    }

    private ObjectNode callRequestBody(String mode) {
        return mapper.createObjectNode().put("clientRequestId", UUID.randomUUID().toString()).put("mode", mode)
                .put("credits", 0);
    }

    ResultActions submit(String member, ObjectNode body) throws Exception {
        return api(member, json(post(REQUESTS), body.toString()));
    }

    long callRequest(String member, ObjectNode body) throws Exception {
        return body(submit(member, body).andExpect(status().isCreated())).get("id").asLong();
    }

    ResultActions requestAction(String email, long requestId, String action) throws Exception {
        return api(email, post(REQUESTS + "/{id}/" + action, requestId));
    }

    ResultActions assignmentAction(String email, long assignmentId, String action) throws Exception {
        return api(email, post(ASSIGNMENTS + "/{id}/" + action, assignmentId));
    }

    long pendingAssignment(String trainer) {
        return jdbc.queryForObject("SELECT id FROM call_assignments WHERE trainer_id = ? AND status = 'PENDING'",
                Long.class, userId(trainer));
    }

    /** 코치 지정 요청, 지금 가능, 수락을 거쳐 통화를 만든다. */
    long call(String member, String trainer) throws Exception {
        long id = callRequest(member, direct(trainer));
        requestAction(trainer, id, "ready").andExpect(status().isOk());
        return body(requestAction(member, id, "accept").andExpect(status().isOk())).get("callId").asLong();
    }

    ResultActions saveProfile(String trainer, ObjectNode body) throws Exception {
        return api(trainer, json(put(PREFIX + "/trainers/me"), body.toString()));
    }

    ObjectNode profile() {
        var body = mapper.createObjectNode().put("bio", "소개").put("feedbackAnswerLimit", 3);
        body.putArray("specialties").add("SQUAT");
        return body;
    }

    // 공통

    int statusOf(ResultActions response) {
        return response.andReturn().getResponse().getStatus();
    }

    String codeOf(ResultActions response) throws Exception {
        JsonNode code = body(response).get("code");
        return code == null ? null : code.asString();
    }

    /** 요청들을 동시에 출발시킨다. 결과는 "상태" 또는 "상태 code"다. */
    List<String> race(Request... requests) {
        var barrier = new CyclicBarrier(requests.length);
        try (var executor = Executors.newFixedThreadPool(requests.length)) {
            var futures = new ArrayList<CompletableFuture<String>>();
            for (var request : requests) {
                futures.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        var response = request.send();
                        int statusCode = statusOf(response);
                        return statusCode < 300 ? Integer.toString(statusCode) : statusCode + " " + codeOf(response);
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }, executor));
            }
            return futures.stream().map(future -> future.orTimeout(30, TimeUnit.SECONDS).join()).toList();
        }
    }

    interface Request {
        ResultActions send() throws Exception;
    }
}
