package com.samgim.credit;

import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CreditEarningsIntegrationTest extends CreditTestSupport {
    private static final String ENTRIES = EARNINGS + "/entries";

    @Autowired TransactionTemplate transaction;

    @Test
    void totalsAndHistoryContainOnlyEarnedOrAcceptedEntries() throws Exception {
        var member = connect(MEMBER);
        var trainer = connect(FIRST);
        grant(MEMBER, 50_000);
        grant(MEMBER, 50_000);
        grant(OTHER, 18_000);

        thread(OTHER, FIRST, 18_000);
        long accepted = thread(MEMBER, FIRST, 18_000);
        ok(FIRST, THREADS + "/{id}/accept", accepted);
        // 수락 전 요청과 통화, 환불한 기록은 빠진다.
        long refused = call(MEMBER, direct(FIRST, 18_000));
        ok(FIRST, REQUESTS + "/{id}/decline", refused);
        long waitingCall = call(MEMBER, direct(FIRST, 18_000));
        assertThat(earned(FIRST)).isZero();
        assertThat(pendingEarnings(FIRST)).isEqualTo(18_000);
        assertThat(read(FIRST, ENTRIES).get("items").size()).isEqualTo(1);

        long callId = startDirect(MEMBER, FIRST, waitingCall);
        assertThat(pendingEarnings(FIRST)).isEqualTo(18_000);
        connectCall(callId, member, trainer);
        jdbc.update("""
                UPDATE credit_entries SET created_at = '2026-01-01T00:00:00Z' WHERE thread_id = ?
                """, accepted);
        jdbc.update("""
                UPDATE credit_entries SET settled_at = '2026-01-02T00:00:00Z' WHERE call_request_id = ?
                """, waitingCall);

        var items = read(FIRST, ENTRIES).get("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).propertyNames()).containsExactly("id", "kind", "status", "credits", "member",
                "occurredAt");
        assertThat(items.get(0).get("kind").asString()).isEqualTo("CALL");
        assertThat(items.get(0).get("occurredAt").asString()).isEqualTo("2026-01-02T00:00:00Z");
        assertThat(items.get(1).get("status").asString()).isEqualTo("HELD");
        assertThat(items.get(1).get("occurredAt").asString()).isEqualTo("2026-01-01T00:00:00Z");
        assertThat(items.get(1).get("member").toString())
                .isEqualTo("{\"id\":%d,\"name\":\"김회원\"}".formatted(userId(MEMBER)));
        assertThat(read(SECOND, ENTRIES).get("items").size()).isZero();

        sendMessage(FIRST, accepted);
        var answered = read(FIRST, ENTRIES).get("items");
        assertThat(answered.get(0).get("kind").asString()).isEqualTo("CHAT");
        assertThat(answered.get(0).get("status").asString()).isEqualTo("DONE");
        assertThat(earned(FIRST)).isEqualTo(36_000);
        assertThat(pendingEarnings(FIRST)).isZero();

        // 탈퇴한 회원의 기록은 member가 null이다.
        jdbc.update("""
                UPDATE credit_entries SET member_id = null, call_request_id = null WHERE call_request_id = ?
                """, waitingCall);
        jdbc.update("UPDATE credit_wallets SET balance = balance + 18000 WHERE member_id = ?", userId(MEMBER));
        assertThat(read(FIRST, ENTRIES).get("items").get(1).get("member").isNull()).isTrue();
    }

    @Test
    void pagesThroughTiedTimes() throws Exception {
        grant(MEMBER, 50_000);
        for (int count = 0; count < 3; count++) {
            long id = thread(MEMBER, SECOND, 16_000);
            ok(SECOND, THREADS + "/{id}/accept", id);
            sendMessage(SECOND, id);
            ok(MEMBER, THREADS + "/{id}/close", id);
        }
        jdbc.update("UPDATE credit_entries SET settled_at = '2026-01-01T00:00:00Z' WHERE kind = 'CHAT'");

        var ids = new ArrayList<Long>();
        String cursor = null;
        do {
            var request = get(ENTRIES).param("size", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(as(SECOND, request).andExpect(status().isOk()));
            page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);

        assertThat(ids).hasSize(3).isSortedAccordingTo((one, two) -> Long.compare(two, one));
    }

    @Test
    void rolledBackChangesSendNoCreditEvents() throws Exception {
        grant(MEMBER, 50_000);
        var member = connect(MEMBER);
        var trainer = connect(FIRST);
        long accepted = thread(MEMBER, FIRST, 18_000);
        ok(FIRST, THREADS + "/{id}/accept", accepted);
        member.await("CREDIT_UPDATED");
        trainer.await("EARNINGS_UPDATED");

        rolledBack(MEMBER, json(post(THREADS), threadBody(SECOND, 16_000).toString()));
        rolledBack(MEMBER, json(post(REQUESTS), direct(FIRST, 18_000).toString()));
        rolledBack(FIRST, json(post(THREADS + "/{id}/messages", accepted), message("답변").toString()));
        rolledBack(MEMBER, post(THREADS + "/{id}/close", accepted));
        rolledBack(MEMBER, json(post(CREDITS + "/charges"),
                "{\"clientChargeId\":\"0c6f2d1e-52a4-4a0c-8a53-5b9d7e7f1c22\",\"credits\":5000}"));

        assertNothingSent(member, MEMBER, "CREDIT_UPDATED");
        assertNothingSent(trainer, FIRST, "EARNINGS_UPDATED");
        assertThat(balance(MEMBER)).isEqualTo(32_000);

        as(MEMBER, json(post(CREDITS + "/charges"),
                "{\"clientChargeId\":\"0c6f2d1e-52a4-4a0c-8a53-5b9d7e7f1c22\",\"credits\":5000}"))
                .andExpect(status().isCreated());
        assertThat(member.await("CREDIT_UPDATED").toString()).isEqualTo("{\"balance\":37000}");
    }

    private void rolledBack(String email, AbstractMockHttpServletRequestBuilder<?> request) {
        transaction.executeWithoutResult(tx -> {
            try {
                assertThat(as(email, request).andReturn().getResponse().getStatus()).isIn(200, 201);
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
            tx.setRollbackOnly();
        });
    }
}
