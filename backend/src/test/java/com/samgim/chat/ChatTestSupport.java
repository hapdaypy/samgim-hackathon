package com.samgim.chat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

abstract class ChatTestSupport extends ApiTestSupport {
    static final String THREADS = PREFIX + "/feedback-threads";
    static final String MEMBER = "member1@example.com";
    static final String OTHER_MEMBER = "member2@example.com";
    static final String TRAINER = "trainer1@example.com";
    static final String OTHER_TRAINER = "trainer2@example.com";
    static final String THIRD_TRAINER = "trainer3@example.com";

    @BeforeEach
    void cleanChat() {
        freePrices();
        jdbc.update("DELETE FROM feedback_messages");
        jdbc.update("DELETE FROM feedback_threads");
        jdbc.update("DELETE FROM videos");
        jdbc.update("DELETE FROM analysis_measurements");
        jdbc.update("DELETE FROM analyses");
        jdbc.update("UPDATE trainer_profiles SET feedback_answer_limit = 3, photo_key = NULL");
    }

    static byte[] mp4() {
        return "\0\0\0\u0018ftypisom\0\0\2\0isommp41....video-data".getBytes(StandardCharsets.ISO_8859_1);
    }

    static AbstractMockHttpServletRequestBuilder<?> upload(String fileName, byte[] bytes, String durationMs) {
        var request = multipart(PREFIX + "/videos").file(new MockMultipartFile("file", fileName, null, bytes));
        return durationMs == null ? request : request.param("durationMs", durationMs);
    }

    long uploadVideo(String email) throws Exception {
        return body(as(email, upload("squat.mp4", mp4(), "14200")).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    long createAnalysis(String email) throws Exception {
        try (InputStream example = getClass().getResourceAsStream("/analysis/squat-request.json")) {
            var content = new ByteArrayOutputStream();
            example.transferTo(content);
            var request = json(post(PREFIX + "/analyses"), content.toString(StandardCharsets.UTF_8));
            return body(as(email, request).andExpect(status().isCreated())).get("id").asLong();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** clientMessageId와 text를 채운 본문. */
    ObjectNode message(String text) {
        return mapper.createObjectNode().put("clientMessageId", UUID.randomUUID().toString()).put("text", text);
    }

    ObjectNode request(String trainer, String text) {
        return message(text).put("trainerId", userId(trainer));
    }

    ResultActions create(String member, ObjectNode body) throws Exception {
        return as(member, json(post(THREADS), withCredits(body).toString()));
    }

    ResultActions send(String email, long threadId, ObjectNode body) throws Exception {
        return as(email, json(post(THREADS + "/{id}/messages", threadId), body.toString()));
    }

    ResultActions act(String email, long threadId, String action) throws Exception {
        return as(email, post(THREADS + "/{id}/" + action, threadId));
    }

    long createThread(String member, String trainer) throws Exception {
        return body(create(member, request(trainer, "질문입니다.")).andExpect(status().isCreated()))
                .get("thread").get("id").asLong();
    }

    long acceptedThread() throws Exception {
        long id = createThread(MEMBER, TRAINER);
        act(TRAINER, id, "accept").andExpect(status().isOk());
        return id;
    }

    JsonNode thread(String email, long threadId) throws Exception {
        return body(as(email, get(THREADS + "/{id}", threadId)).andExpect(status().isOk()));
    }

    /** 두 요청을 함께 출발시키고 응답을 돌려준다. */
    List<ResultActions> together(Request first, Request second) {
        var start = new CountDownLatch(1);
        var responses = List.of(first, second).stream()
                .map(request -> CompletableFuture.supplyAsync(() -> {
                    try {
                        start.await();
                        return request.send();
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }))
                .toList();
        start.countDown();
        return responses.stream().map(response -> response.orTimeout(20, TimeUnit.SECONDS).join()).toList();
    }

    static int statusOf(ResultActions response) {
        return response.andReturn().getResponse().getStatus();
    }

    interface Request {
        ResultActions send() throws Exception;
    }
}
