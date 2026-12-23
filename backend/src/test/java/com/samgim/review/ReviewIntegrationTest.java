package com.samgim.review;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 진행 중으로 만들어 둔 통화를 정리 작업이 끝내지 않게 한다.
@TestPropertySource(properties = "app.call.peer-left-timeout=1h")
class ReviewIntegrationTest extends RealtimeTestSupport {
    private static final String MEMBER = "member1@example.com";
    private static final String OTHER_MEMBER = "member2@example.com";
    private static final String TRAINER = "trainer1@example.com";
    private static final String OTHER_TRAINER = "trainer2@example.com";
    private static final String THREADS = "/feedback-threads";
    private static final String CALLS = "/calls";
    private static final String GOOD = "{\"rating\":5,\"text\":\"설명이 쉬워요.\"}";

    @BeforeEach
    @AfterEach
    void clean() {
        for (String table : List.of("reviews", "calls", "call_assignments", "call_requests", "feedback_messages",
                "feedback_threads")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {THREADS, CALLS})
    void createsThenReplacesOneReviewVisibleToBothParticipants(String kind) throws Exception {
        long id = finished(kind);
        assertThat(detail(MEMBER, kind, id).get("review").isNull()).isTrue();

        var created = body(review(MEMBER, kind, id, "{\"rating\":4}").andExpect(status().isOk()));

        var first = created.get("review");
        assertThat(first.propertyNames()).containsExactly("rating", "text", "createdAt", "updatedAt");
        assertThat(first.get("rating").asInt()).isEqualTo(4);
        assertThat(first.get("text").isNull()).isTrue();
        assertThat(first.get("updatedAt")).isEqualTo(first.get("createdAt"));

        var replaced = body(review(MEMBER, kind, id, "{\"rating\":5,\"text\":\"  좋았어요 \\n\"}")
                .andExpect(status().isOk()));

        var second = replaced.get("review");
        assertThat(second.get("rating").asInt()).isEqualTo(5);
        assertThat(second.get("text").asString()).isEqualTo("좋았어요");
        assertThat(second.get("createdAt")).isEqualTo(first.get("createdAt"));
        assertThat(Instant.parse(second.get("updatedAt").asString()))
                .isAfter(Instant.parse(first.get("updatedAt").asString()));
        assertThat(reviewCount()).isEqualTo(1);
        for (String email : List.of(MEMBER, TRAINER)) {
            assertThat(detail(email, kind, id)).isEqualTo(replaced);
            assertThat(list(email, kind).get(0)).isEqualTo(replaced);
        }

        review(MEMBER, kind, id, "{\"rating\":5,\"text\":\"   \"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.review.text").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {THREADS, CALLS})
    void rejectsInvalidInput(String kind) throws Exception {
        long id = finished(kind);
        for (String rating : List.of("0", "6", "4.5", "\"5\"", "null")) {
            assertError(review(MEMBER, kind, id, "{\"rating\":" + rating + "}"), 400, "INVALID_INPUT");
        }
        assertError(review(MEMBER, kind, id, "{}"), 400, "INVALID_INPUT");
        assertError(review(MEMBER, kind, id, withText("가".repeat(501))), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("text"));
        assertThat(reviewCount()).isZero();

        review(MEMBER, kind, id, withText(" " + "😀".repeat(500) + " ")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {THREADS, CALLS})
    void onlyTheMemberOfTheCoachingCanReview(String kind) throws Exception {
        long id = finished(kind);

        assertError(review(TRAINER, kind, id, GOOD), 403, "FORBIDDEN");
        assertError(review(OTHER_MEMBER, kind, id, GOOD), 404, "NOT_FOUND");
        assertError(review(OTHER_TRAINER, kind, id, GOOD), 404, "NOT_FOUND");
        assertError(review(MEMBER, kind, id + 1000, GOOD), 404, "NOT_FOUND");
        perform(json(put(PREFIX + kind + "/{id}/review", id), GOOD)).andExpect(status().isUnauthorized());
        assertThat(reviewCount()).isZero();
    }

    @Test
    void threadMustBeClosedWithAnAnswer() throws Exception {
        for (String state : List.of("REQUESTED", "WAITING_ANSWER", "ANSWERED", "DECLINED", "CANCELED")) {
            long id = thread(state, 1);
            assertError(review(MEMBER, THREADS, id, GOOD), 409, "INVALID_STATE");
            jdbc.update("DELETE FROM feedback_threads");
        }
        assertError(review(MEMBER, THREADS, thread("CLOSED", 0), GOOD), 409, "ANSWER_REQUIRED");
        assertThat(reviewCount()).isZero();
    }

    @Test
    void callMustHaveBeenConnectedAndEnded() throws Exception {
        for (String state : List.of("CONNECTING", "IN_PROGRESS", "FAILED")) {
            long id = call(state);
            assertError(review(MEMBER, CALLS, id, GOOD), 409, "INVALID_STATE");
            jdbc.update("DELETE FROM calls");
        }
        assertThat(reviewCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {THREADS, CALLS})
    void concurrentSavesKeepOneReview(String kind) throws Exception {
        long id = finished(kind);
        for (int round = 0; round < 5; round++) {
            jdbc.update("DELETE FROM reviews");
            var start = new CountDownLatch(1);
            var results = new ArrayList<CompletableFuture<Integer>>();
            for (int i = 0; i < 4; i++) {
                results.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        start.await();
                        return review(MEMBER, kind, id, GOOD).andReturn().getResponse().getStatus();
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }));
            }
            start.countDown();
            for (var result : results) {
                assertThat(result.get(20, TimeUnit.SECONDS)).isEqualTo(200);
            }
            assertThat(reviewCount()).isEqualTo(1);
        }
    }

    @Test
    void threadReviewNotifiesBothWithoutReordering() throws Exception {
        long older = thread("CLOSED", 1);
        long newer = thread("CLOSED", 1);
        jdbc.update("UPDATE feedback_threads SET last_message_at = now() - interval '1 day' WHERE id = ?", older);
        var member = connect(MEMBER);
        var trainer = connect(TRAINER);

        var saved = body(review(MEMBER, THREADS, older, GOOD).andExpect(status().isOk()));

        assertThat(member.await("THREAD_UPDATED")).isEqualTo(saved);
        assertThat(trainer.await("THREAD_UPDATED")).isEqualTo(saved);
        assertThat(list(MEMBER, THREADS).values().stream().map(item -> item.get("id").asLong()))
                .containsExactly(newer, older);
    }

    @Test
    void callReviewSendsNoEvent() throws Exception {
        long id = call("ENDED");
        var member = connect(MEMBER);
        var trainer = connect(TRAINER);

        review(MEMBER, CALLS, id, GOOD).andExpect(status().isOk());

        assertNothingSent(member, MEMBER, "CALL_UPDATED");
        assertNothingSent(trainer, TRAINER, "CALL_UPDATED");
    }

    private long finished(String kind) {
        return kind.equals(THREADS) ? thread("CLOSED", 1) : call("ENDED");
    }

    private long thread(String state, int answersUsed) {
        return jdbc.queryForObject("""
                INSERT INTO feedback_threads (member_id, trainer_id, status, answer_limit, answers_used,
                                              last_message_at, created_at)
                VALUES (?, ?, ?, 3, ?, now(), now()) RETURNING id
                """, Long.class, userId(MEMBER), userId(TRAINER), state, answersUsed);
    }

    private long call(String state) {
        long request = jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at)
                VALUES (?, ?, 'DIRECT', 'ACCEPTED', now(), now() + interval '1 day') RETURNING id
                """, Long.class, userId(MEMBER), userId(TRAINER));
        return jdbc.queryForObject("""
                INSERT INTO calls (call_request_id, member_id, trainer_id, status, created_at, ended_at)
                VALUES (?, ?, ?, ?, now(), CASE WHEN ? IN ('ENDED', 'FAILED') THEN now() END) RETURNING id
                """, Long.class, request, userId(MEMBER), userId(TRAINER), state, state);
    }

    private ResultActions review(String email, String kind, long id, String body) throws Exception {
        return as(email, json(put(PREFIX + kind + "/{id}/review", id), body));
    }

    private JsonNode detail(String email, String kind, long id) throws Exception {
        return body(as(email, get(PREFIX + kind + "/{id}", id)).andExpect(status().isOk()));
    }

    private JsonNode list(String email, String kind) throws Exception {
        return body(as(email, get(PREFIX + kind)).andExpect(status().isOk())).get("items");
    }

    private String withText(String text) {
        return mapper.createObjectNode().put("rating", 5).put("text", text).toString();
    }

    private int reviewCount() {
        return jdbc.queryForObject("SELECT count(*) FROM reviews", Integer.class);
    }
}
