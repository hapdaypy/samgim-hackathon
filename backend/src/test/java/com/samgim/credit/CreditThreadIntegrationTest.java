package com.samgim.credit;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CreditThreadIntegrationTest extends CreditTestSupport {
    @Test
    void requiresIntegerCredits() throws Exception {
        for (String credits : List.of("null", "-1", "1.5", "18000.0", "\"18000\"", "99999999999")) {
            String body = threadBody(FIRST, 0).toString().replace("\"credits\":0", "\"credits\":" + credits);
            assertError(as(MEMBER, json(post(THREADS), body)), 400, "INVALID_INPUT");
        }
        assertError(createThread(MEMBER, threadBody(FIRST, 0).without("credits")), 400, "INVALID_INPUT");
        assertThat(count("SELECT count(*) FROM feedback_threads")).isZero();
    }

    @Test
    void holdsCreditsWhenTheThreadIsCreated() throws Exception {
        grant(MEMBER, 30_000);

        var response = body(createThread(MEMBER, threadBody(FIRST, 18_000)).andExpect(status().isCreated()));

        assertPayment(response.get("thread"), 18_000, "HELD");
        assertThat(balance(MEMBER)).isEqualTo(12_000);
        assertThat(earned(FIRST)).isZero();
        assertThat(pendingEarnings(FIRST)).isZero();
    }

    @Test
    void priceAndBalanceErrorsLeaveNothingAndFollowTheOrder() throws Exception {
        price(FIRST, null);
        assertError(createThread(MEMBER, threadBody(FIRST, 18_000)), 409, "PRICE_NOT_SET");
        price(FIRST, 18_000);
        assertError(createThread(MEMBER, threadBody(FIRST, 17_000)), 409, "PRICE_CHANGED");
        assertError(createThread(MEMBER, threadBody(FIRST, 18_000)), 409, "NOT_ENOUGH_CREDIT");
        assertThat(count("SELECT count(*) FROM feedback_threads")).isZero();
        assertThat(count("SELECT count(*) FROM feedback_messages")).isZero();
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();

        grant(MEMBER, 18_000);
        var sent = threadBody(FIRST, 18_000);
        createThread(MEMBER, sent).andExpect(status().isCreated());

        // 진행 중인 대화가 가격보다 먼저, 재전송이 그보다 먼저다.
        price(FIRST, null);
        assertError(createThread(MEMBER, threadBody(FIRST, 17_000)), 409, "THREAD_ALREADY_OPEN");
        createThread(MEMBER, sent).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM feedback_threads")).isEqualTo(1);
    }

    @Test
    void freeThreadsNeedNoBalanceAndHaveNoPayment() throws Exception {
        var response = body(createThread(MEMBER, threadBody(THIRD, 0)).andExpect(status().isCreated()));
        long id = response.get("thread").get("id").asLong();

        assertThat(response.get("thread").get("payment").isNull()).isTrue();
        ok(THIRD, THREADS + "/{id}/accept", id);
        assertThat(sendMessage(THIRD, id).get("thread").get("payment").isNull()).isTrue();
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();
        assertError(createThread(OTHER, threadBody(THIRD, 1_000)), 409, "PRICE_CHANGED");
    }

    @Test
    void resendingDoesNotChargeAgain() throws Exception {
        grant(MEMBER, 18_000);
        var sent = threadBody(FIRST, 18_000);
        var first = body(createThread(MEMBER, sent).andExpect(status().isCreated()));

        price(FIRST, 20_000);
        var again = body(createThread(MEMBER, sent).andExpect(status().isOk()));

        assertThat(again.get("thread").get("id")).isEqualTo(first.get("thread").get("id"));
        assertThat(balance(MEMBER)).isZero();
        assertThat(count("SELECT count(*) FROM credit_entries WHERE kind = 'CHAT'")).isEqualTo(1);
        for (ObjectNode changed : List.of(sent.deepCopy().put("credits", 20_000),
                sent.deepCopy().put("trainerId", userId(SECOND)))) {
            assertError(createThread(MEMBER, changed), 400, "INVALID_INPUT");
        }
    }

    @Test
    void firstAnswerSettlesOnce() throws Exception {
        grant(MEMBER, 30_000);
        long id = thread(MEMBER, FIRST, 18_000);
        sendMessage(MEMBER, id);
        ok(FIRST, THREADS + "/{id}/accept", id);

        var answered = sendMessage(FIRST, id).get("thread");
        assertPayment(answered, 18_000, "DONE");
        var settledAt = settledAt(id);
        assertThat(settledAt).isNotNull();

        sendMessage(MEMBER, id);
        sendMessage(FIRST, id);
        sendMessage(MEMBER, id);
        assertThat(settledAt(id)).isEqualTo(settledAt);
        assertThat(balance(MEMBER)).isEqualTo(12_000);
        assertThat(earned(FIRST)).isEqualTo(18_000);
    }

    @Test
    void endingWithoutAnAnswerRefunds() throws Exception {
        grant(MEMBER, 18_000);

        long declined = thread(MEMBER, FIRST, 18_000);
        assertPayment(ok(FIRST, THREADS + "/{id}/decline", declined), 18_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);

        long canceled = thread(MEMBER, FIRST, 18_000);
        assertPayment(ok(MEMBER, THREADS + "/{id}/cancel", canceled), 18_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);

        long ended = thread(MEMBER, FIRST, 18_000);
        ok(FIRST, THREADS + "/{id}/accept", ended);
        assertThat(pendingEarnings(FIRST)).isEqualTo(18_000);
        assertPayment(ok(MEMBER, THREADS + "/{id}/close", ended), 18_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);
        assertThat(pendingEarnings(FIRST)).isZero();

        long expired = thread(MEMBER, FIRST, 18_000);
        overdueThread(expired);
        awaitStatus("feedback_threads", expired, "EXPIRED");
        assertPayment(read(MEMBER, THREADS + "/{id}", expired), 18_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);
        assertThat(earned(FIRST)).isZero();
    }

    @Test
    void endingAfterAnAnswerKeepsTheCharge() throws Exception {
        grant(MEMBER, 50_000);
        grant(MEMBER, 10_000);

        long ended = answered(FIRST, 18_000);
        assertPayment(ok(MEMBER, THREADS + "/{id}/close", ended), 18_000, "DONE");

        long agreed = answered(SECOND, 16_000);
        ok(SECOND, THREADS + "/{id}/close-request", agreed);
        assertPayment(ok(MEMBER, THREADS + "/{id}/close-request/accept", agreed), 16_000, "DONE");

        jdbc.update("UPDATE trainer_profiles SET feedback_answer_limit = 1");
        long limited = answered(FIRST, 18_000);
        var thread = read(MEMBER, THREADS + "/{id}", limited);
        assertThat(thread.get("closeReason").asString()).isEqualTo("LIMIT_REACHED");
        assertPayment(thread, 18_000, "DONE");

        assertThat(balance(MEMBER)).isEqualTo(8_000);
        assertThat(earned(FIRST)).isEqualTo(36_000);
        assertThat(earned(SECOND)).isEqualTo(16_000);
    }

    @Test
    void laterPriceChangesDoNotAffectTheHeldAmount() throws Exception {
        grant(MEMBER, 30_000);
        long refunded = thread(MEMBER, FIRST, 18_000);
        price(FIRST, 30_000);
        ok(FIRST, THREADS + "/{id}/decline", refunded);
        assertThat(balance(MEMBER)).isEqualTo(30_000);

        price(FIRST, 18_000);
        long settled = thread(MEMBER, FIRST, 18_000);
        price(FIRST, null);
        ok(FIRST, THREADS + "/{id}/accept", settled);
        assertPayment(sendMessage(FIRST, settled).get("thread"), 18_000, "DONE");
        assertThat(earned(FIRST)).isEqualTo(18_000);
    }

    @Test
    void paymentIsInListsDetailsMessagesAndEvents() throws Exception {
        grant(MEMBER, 18_000);
        var member = connect(MEMBER);
        var trainer = connect(FIRST);

        long id = thread(MEMBER, FIRST, 18_000);

        assertPayment(member.await("THREAD_UPDATED"), 18_000, "HELD");
        assertThat(member.await("CREDIT_UPDATED").toString()).isEqualTo("{\"balance\":0}");
        assertPayment(read(MEMBER, THREADS).get("items").get(0), 18_000, "HELD");
        assertPayment(read(MEMBER, THREADS + "/{id}", id), 18_000, "HELD");
        assertPayment(read(FIRST, THREADS + "/{id}", id), 18_000, "HELD");
        assertPayment(sendMessage(MEMBER, id).get("thread"), 18_000, "HELD");

        ok(FIRST, THREADS + "/{id}/accept", id);
        assertThat(trainer.await("EARNINGS_UPDATED").toString()).isEqualTo("{\"total\":0,\"pending\":18000}");
        sendMessage(FIRST, id);
        member.await("THREAD_UPDATED", data -> data.get("payment").get("status").asString().equals("DONE"));
        assertThat(trainer.await("EARNINGS_UPDATED").toString()).isEqualTo("{\"total\":18000,\"pending\":0}");
        // 확정은 회원의 잔액을 바꾸지 않는다.
        assertNothingSent(member, MEMBER, "CREDIT_UPDATED");
    }

    @Test
    void unacceptedThreadExpiresSevenDaysAfterCreation() throws Exception {
        grant(MEMBER, 18_000);
        var member = connect(MEMBER);
        var trainer = connect(FIRST);
        long id = thread(MEMBER, FIRST, 18_000);
        member.await("CREDIT_UPDATED");
        jdbc.update("UPDATE feedback_threads SET created_at = now() - interval '6 days 23 hours' WHERE id = ?", id);
        sendMessage(MEMBER, id);
        var item = read(FIRST, PREFIX + "/trainers/me/requests").get("items").get(0);
        assertThat(Duration.between(Instant.parse(item.get("requestedAt").asString()),
                Instant.parse(item.get("expiresAt").asString()))).isEqualTo(Duration.ofDays(7));

        overdueThread(id);
        awaitStatus("feedback_threads", id, "EXPIRED");

        member.await("THREAD_UPDATED", data -> data.get("status").asString().equals("EXPIRED")
                && data.get("payment").get("status").asString().equals("REFUNDED"));
        assertThat(trainer.await("REQUEST_REMOVED").toString())
                .isEqualTo("{\"kind\":\"FEEDBACK\",\"id\":%d}".formatted(id));
        assertThat(member.await("CREDIT_UPDATED").toString()).isEqualTo("{\"balance\":18000}");
        assertThat(read(FIRST, PREFIX + "/trainers/me/requests").get("items").size()).isZero();
        assertError(act(FIRST, THREADS + "/{id}/accept", id), 409, "INVALID_STATE");
        assertError(as(FIRST, get(THREADS + "/{id}", id)), 404, "NOT_FOUND");
        assertThat(read(MEMBER, THREADS + "?state=ENDED").get("items").get(0).get("status").asString())
                .isEqualTo("EXPIRED");
        assertThat(read(FIRST, THREADS).get("items").size()).isZero();
        // 같은 트레이너에게 새로 요청할 수 있다.
        thread(MEMBER, FIRST, 18_000);
    }

    @Test
    void acceptedThreadsNeverExpireAndInboxHasNoDeadline() throws Exception {
        long id = thread(MEMBER, THIRD, 0);
        ok(THIRD, THREADS + "/{id}/accept", id);
        overdueThread(id);

        var item = read(THIRD, PREFIX + "/trainers/me/requests").get("items").get(0);

        assertThat(item.get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(item.get("expiresAt").isNull()).isTrue();
    }

    @Test
    void threadsFromBeforeCreditsHaveNoPayment() throws Exception {
        long declined = oldThread(FIRST);
        long expired = oldThread(SECOND);

        assertThat(ok(FIRST, THREADS + "/{id}/decline", declined).get("payment").isNull()).isTrue();
        overdueThread(expired);
        awaitStatus("feedback_threads", expired, "EXPIRED");

        assertThat(read(MEMBER, THREADS + "/{id}", expired).get("payment").isNull()).isTrue();
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();
    }

    private long answered(String trainer, int credits) throws Exception {
        long id = thread(MEMBER, trainer, credits);
        ok(trainer, THREADS + "/{id}/accept", id);
        sendMessage(trainer, id);
        return id;
    }

    private long oldThread(String trainer) {
        long id = jdbc.queryForObject("""
                INSERT INTO feedback_threads (member_id, trainer_id, status, answer_limit, last_message_at, created_at)
                VALUES (?, ?, 'REQUESTED', 3, now(), now()) RETURNING id
                """, Long.class, userId(MEMBER), userId(trainer));
        jdbc.update("""
                INSERT INTO feedback_messages (thread_id, sender_id, client_message_id, text, created_at)
                VALUES (?, ?, gen_random_uuid(), '예전 질문', now())
                """, id, userId(MEMBER));
        return id;
    }

    private Object settledAt(long threadId) {
        return jdbc.queryForObject("SELECT settled_at FROM credit_entries WHERE thread_id = ?", Object.class,
                threadId);
    }
}
