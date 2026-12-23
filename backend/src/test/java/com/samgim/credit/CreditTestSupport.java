package com.samgim.credit;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 트레이너 가격은 1번 18000, 2번 16000, 3번 무료로 시작한다. 끝날 때마다 잔액 식을 확인한다. */
@TestPropertySource(properties = "app.credit.test-charge-enabled=true")
abstract class CreditTestSupport extends RealtimeTestSupport {
    static final String THREADS = PREFIX + "/feedback-threads";
    static final String REQUESTS = PREFIX + "/call-requests";
    static final String ASSIGNMENTS = PREFIX + "/call-assignments";
    static final String CREDITS = PREFIX + "/credits";
    static final String EARNINGS = PREFIX + "/trainers/me/earnings";
    static final String MEMBER = "member1@example.com";
    static final String OTHER = "member2@example.com";
    static final String FIRST = "trainer1@example.com";
    static final String SECOND = "trainer2@example.com";
    static final String THIRD = "trainer3@example.com";

    @BeforeEach
    void prepare() {
        deleteAll();
        price(FIRST, 18_000);
        price(SECOND, 16_000);
        price(THIRD, 0);
        jdbc.update("UPDATE trainer_profiles SET is_available = true, feedback_answer_limit = 3");
    }

    @AfterEach
    void verifyAndClean() {
        assertBalances();
        deleteAll();
        jdbc.update("UPDATE trainer_profiles SET is_available = (user_id <> ?), feedback_answer_limit = 3",
                userId(SECOND));
        jdbc.update("UPDATE trainer_profiles SET call_price = NULL, feedback_price = NULL");
    }

    private void deleteAll() {
        for (String table : List.of("credit_entries", "credit_wallets", "reviews", "calls", "call_assignments",
                "call_requests", "feedback_messages", "feedback_threads", "videos", "analysis_measurements",
                "analyses")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    /** 잔액 = 충전 합계 − HELD와 DONE인 사용 합계. */
    void assertBalances() {
        var broken = jdbc.queryForList("""
                SELECT u.email, COALESCE(w.balance, 0) AS balance, COALESCE(e.expected, 0) AS expected
                FROM users u
                LEFT JOIN credit_wallets w ON w.member_id = u.id
                LEFT JOIN (SELECT member_id,
                                  SUM(CASE WHEN kind = 'CHARGE' THEN credits
                                           WHEN status IN ('HELD', 'DONE') THEN -credits ELSE 0 END) AS expected
                           FROM credit_entries GROUP BY member_id) e ON e.member_id = u.id
                WHERE COALESCE(w.balance, 0) <> COALESCE(e.expected, 0)
                """);
        assertThat(broken).isEmpty();
        assertThat(count("SELECT count(*) FROM credit_entries WHERE kind <> 'CHARGE' AND "
                + "(settled_at IS NOT NULL AND refunded_at IS NOT NULL)")).isZero();
    }

    void price(String trainer, Integer price) {
        jdbc.update("UPDATE trainer_profiles SET call_price = ?, feedback_price = ? WHERE user_id = ?",
                price, price, userId(trainer));
    }

    void grant(String member, int credits) {
        long id = userId(member);
        jdbc.update("""
                INSERT INTO credit_wallets (member_id, balance) VALUES (?, ?)
                ON CONFLICT (member_id) DO UPDATE SET balance = credit_wallets.balance + excluded.balance
                """, id, credits);
        jdbc.update("""
                INSERT INTO credit_entries (kind, status, credits, member_id, client_charge_id, created_at, settled_at)
                VALUES ('CHARGE', 'DONE', ?, ?, ?, now(), now())
                """, credits, id, UUID.randomUUID());
    }

    long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    long balance(String member) throws Exception {
        return read(member, CREDITS).get("balance").asLong();
    }

    long earned(String trainer) throws Exception {
        return read(trainer, EARNINGS).get("total").asLong();
    }

    long pendingEarnings(String trainer) throws Exception {
        return read(trainer, EARNINGS).get("pending").asLong();
    }

    JsonNode read(String email, String url, Object... variables) throws Exception {
        return body(as(email, get(url, variables)).andExpect(status().isOk()));
    }

    ResultActions act(String email, String url, Object... variables) throws Exception {
        return as(email, post(url, variables));
    }

    JsonNode ok(String email, String url, Object... variables) throws Exception {
        return body(act(email, url, variables).andExpect(status().isOk()));
    }

    ObjectNode message(String text) {
        return mapper.createObjectNode().put("clientMessageId", UUID.randomUUID().toString()).put("text", text);
    }

    ObjectNode threadBody(String trainer, int credits) {
        return message("질문입니다.").put("trainerId", userId(trainer)).put("credits", credits);
    }

    ResultActions createThread(String member, ObjectNode body) throws Exception {
        return as(member, json(post(THREADS), body.toString()));
    }

    long thread(String member, String trainer, int credits) throws Exception {
        return body(createThread(member, threadBody(trainer, credits)).andExpect(status().isCreated()))
                .get("thread").get("id").asLong();
    }

    JsonNode sendMessage(String email, long threadId) throws Exception {
        return body(as(email, json(post(THREADS + "/{id}/messages", threadId), message("이어서").toString()))
                .andExpect(status().isCreated()));
    }

    ObjectNode direct(String trainer, int credits) {
        return mapper.createObjectNode().put("clientRequestId", UUID.randomUUID().toString()).put("mode", "DIRECT")
                .put("trainerId", userId(trainer)).put("credits", credits);
    }

    ObjectNode auto(int credits) {
        return mapper.createObjectNode().put("clientRequestId", UUID.randomUUID().toString()).put("mode", "AUTO")
                .put("credits", credits);
    }

    ResultActions submit(String member, ObjectNode body) throws Exception {
        return as(member, json(post(REQUESTS), body.toString()));
    }

    long call(String member, ObjectNode body) throws Exception {
        return body(submit(member, body).andExpect(status().isCreated())).get("id").asLong();
    }

    JsonNode request(String member, long requestId) throws Exception {
        return read(member, REQUESTS + "/{id}", requestId);
    }

    long assignment(String trainer) {
        return jdbc.queryForObject("SELECT id FROM call_assignments WHERE status = 'PENDING' AND trainer_id = ?",
                Long.class, userId(trainer));
    }

    /** 지정 요청을 '지금 가능'과 수락까지 진행해 연결 중인 통화를 만든다. */
    long startDirect(String member, String trainer, long requestId) throws Exception {
        ok(trainer, REQUESTS + "/{id}/ready", requestId);
        return ok(member, REQUESTS + "/{id}/accept", requestId).get("callId").asLong();
    }

    long callOf(long requestId) {
        return jdbc.queryForObject("SELECT id FROM calls WHERE call_request_id = ?", Long.class, requestId);
    }

    void connectCall(long callId, RealtimeClient member, RealtimeClient trainer) {
        member.send("CALL_CONNECTED", Map.of("callId", callId));
        trainer.send("CALL_CONNECTED", Map.of("callId", callId));
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "SELECT status FROM calls WHERE id = ?", String.class, callId).equals("IN_PROGRESS"));
    }

    void assertPayment(JsonNode node, int credits, String status) {
        assertThat(node.get("payment").get("credits").asInt()).isEqualTo(credits);
        assertThat(node.get("payment").get("status").asString()).isEqualTo(status);
    }

    /** 요청의 상태가 그 값이 될 때까지 기다린다(스케줄러). */
    void awaitStatus(String table, long id, String expected) {
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "SELECT status FROM " + table + " WHERE id = ?", String.class, id).equals(expected));
    }

    void overdueThread(long threadId) {
        jdbc.update("UPDATE feedback_threads SET created_at = now() - interval '7 days 1 second' WHERE id = ?",
                threadId);
    }

    /** 두 요청을 함께 출발시키고 상태 코드를 돌려준다. */
    static List<Integer> together(Request first, Request second) {
        var start = new CountDownLatch(1);
        var responses = List.of(first, second).stream()
                .map(request -> CompletableFuture.supplyAsync(() -> {
                    try {
                        start.await();
                        return request.send().andReturn().getResponse().getStatus();
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }))
                .toList();
        start.countDown();
        return responses.stream().map(response -> response.orTimeout(20, TimeUnit.SECONDS).join()).toList();
    }

    interface Request {
        ResultActions send() throws Exception;
    }
}
