package com.samgim.credit;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class CreditConcurrencyIntegrationTest extends CreditTestSupport {
    @Autowired TransactionTemplate transaction;

    @Test
    void twoRequestsCannotSpendTheSameCredits() throws Exception {
        price(SECOND, 18_000);
        for (int round = 0; round < 5; round++) {
            reset();
            grant(MEMBER, 18_000);

            var statuses = together(() -> createThread(MEMBER, threadBody(FIRST, 18_000)),
                    () -> createThread(MEMBER, threadBody(SECOND, 18_000)));

            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
            assertThat(balance(MEMBER)).isZero();
            assertBalances();
        }
    }

    @Test
    void chatAndCallRequestsDoNotOverspendOrDeadlock() throws Exception {
        for (int round = 0; round < 10; round++) {
            reset();
            grant(MEMBER, 18_000);

            var statuses = together(() -> createThread(MEMBER, threadBody(FIRST, 18_000)),
                    () -> submit(MEMBER, direct(FIRST, 18_000)));

            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
            assertThat(balance(MEMBER)).isZero();
            assertBalances();
        }
    }

    @Test
    void racingCancelAndDeclineRefundsOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            reset();
            grant(MEMBER, 34_000);
            long call = call(MEMBER, direct(FIRST, 18_000));
            long thread = thread(MEMBER, SECOND, 16_000);

            assertThat(together(() -> act(MEMBER, REQUESTS + "/{id}/cancel", call),
                    () -> act(FIRST, REQUESTS + "/{id}/decline", call))).containsExactlyInAnyOrder(200, 409);
            assertThat(together(() -> act(MEMBER, THREADS + "/{id}/cancel", thread),
                    () -> act(SECOND, THREADS + "/{id}/decline", thread))).containsExactlyInAnyOrder(200, 409);

            assertThat(balance(MEMBER)).isEqualTo(34_000);
            assertBalances();
        }
    }

    @Test
    void racingFirstAnswerAndMemberCloseEndsOneWay() throws Exception {
        for (int round = 0; round < 8; round++) {
            reset();
            grant(MEMBER, 18_000);
            long id = thread(MEMBER, FIRST, 18_000);
            ok(FIRST, THREADS + "/{id}/accept", id);

            var statuses = together(
                    () -> as(FIRST, json(post(THREADS + "/{id}/messages", id), message("답변").toString())),
                    () -> act(MEMBER, THREADS + "/{id}/close", id));

            assertThat(statuses.get(1)).isEqualTo(200);
            boolean answered = statuses.get(0) == 201;
            assertThat(entryStatus()).isEqualTo(answered ? "DONE" : "REFUNDED");
            assertThat(balance(MEMBER)).isEqualTo(answered ? 0 : 18_000);
            assertBalances();
        }
    }

    @Test
    void racingConnectionAndTimeoutEndsOneWay() throws Exception {
        var member = connect(MEMBER);
        var trainer = connect(FIRST);
        for (int round = 0; round < 6; round++) {
            reset();
            grant(MEMBER, 18_000);
            long id = call(MEMBER, direct(FIRST, 18_000));
            long callId = startDirect(MEMBER, FIRST, id);
            member.send("CALL_CONNECTED", Map.of("callId", callId));
            // 두 번째 연결 알림과 연결 시간 초과를 겹친다.
            var connection = CompletableFuture.runAsync(
                    () -> trainer.send("CALL_CONNECTED", Map.of("callId", callId)));
            jdbc.update("UPDATE calls SET created_at = now() - interval '29.99 seconds' WHERE id = ?", callId);
            connection.get(10, TimeUnit.SECONDS);

            await().atMost(Duration.ofSeconds(10)).until(() -> !entryStatus().equals("HELD"));
            String call = jdbc.queryForObject("SELECT status FROM calls WHERE id = ?", String.class, callId);
            assertThat(entryStatus()).isEqualTo(call.equals("FAILED") ? "REFUNDED" : "DONE");
            assertThat(balance(MEMBER)).isEqualTo(call.equals("FAILED") ? 18_000 : 0);
            assertBalances();
            jdbc.update("UPDATE calls SET status = 'ENDED' WHERE id = ?", callId);
        }
    }

    /**
     * 당사자의 사용자 행을 잡아 두면 모든 경로가 거기서 멈춰야 한다. 멈춘 동안 CallLock은 잡혀 있고,
     * 대화·요청과 지갑은 아직 잠기지 않았어야 한다.
     */
    @Test
    void everyPathLocksUsersBeforeRowsAndWallets() throws Exception {
        connect(FIRST);
        connect(SECOND);
        grant(MEMBER, 50_000);
        grant(MEMBER, 50_000);

        assertLocksUsersFirst(FIRST, prepared(MEMBER, json(post(THREADS), threadBody(FIRST, 18_000).toString())), 201);
        long thread = jdbc.queryForObject("SELECT id FROM feedback_threads", Long.class);
        assertLocksUsersFirst(FIRST, prepared(FIRST, post(THREADS + "/{id}/accept", thread)), 200);
        assertLocksUsersFirst(FIRST,
                prepared(MEMBER, json(post(THREADS + "/{id}/messages", thread), message("추가").toString())), 201);
        assertLocksUsersFirst(FIRST, prepared(MEMBER, post(THREADS + "/{id}/close", thread)), 200);
        long declined = thread(MEMBER, SECOND, 16_000);
        assertLocksUsersFirst(SECOND, prepared(SECOND, post(THREADS + "/{id}/decline", declined)), 200);
        long expiring = thread(MEMBER, SECOND, 16_000);
        assertSchedulerLocksUsersFirst(SECOND, () -> overdueThread(expiring), "feedback_threads", expiring,
                "EXPIRED");

        assertLocksUsersFirst(FIRST, prepared(MEMBER, json(post(REQUESTS), direct(FIRST, 18_000).toString())), 201);
        long request = jdbc.queryForObject("SELECT max(id) FROM call_requests", Long.class);
        assertLocksUsersFirst(FIRST, prepared(FIRST, post(REQUESTS + "/{id}/ready", request)), 200);
        assertLocksUsersFirst(FIRST, prepared(MEMBER, post(REQUESTS + "/{id}/accept", request)), 200);
        assertLocksUsersFirst(FIRST, prepared(FIRST, post(PREFIX + "/calls/{id}/end", callOf(request))), 200);
        long refused = call(MEMBER, direct(FIRST, 18_000));
        assertLocksUsersFirst(FIRST, prepared(FIRST, post(REQUESTS + "/{id}/decline", refused)), 200);
        long canceled = call(MEMBER, direct(FIRST, 18_000));
        assertLocksUsersFirst(FIRST, prepared(MEMBER, post(REQUESTS + "/{id}/cancel", canceled)), 200);
        long stale = call(MEMBER, direct(FIRST, 18_000));
        assertSchedulerLocksUsersFirst(FIRST, () -> jdbc.update(
                "UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?", stale),
                "call_requests", stale, "EXPIRED");

        long unconnected = call(MEMBER, direct(FIRST, 18_000));
        long callId = startDirect(MEMBER, FIRST, unconnected);
        assertSchedulerLocksUsersFirst(FIRST, () -> jdbc.update(
                "UPDATE calls SET created_at = now() - interval '31 seconds' WHERE id = ?", callId),
                "calls", callId, "FAILED");

        long timedOut = call(MEMBER, auto(18_000));
        long pending = assignment(FIRST);
        assertSchedulerLocksUsersFirst(FIRST, () -> jdbc.update(
                "UPDATE call_assignments SET expires_at = now() - interval '1 second' WHERE id = ?", pending),
                "call_assignments", pending, "TIMED_OUT");
        ok(MEMBER, REQUESTS + "/{id}/cancel", timedOut);

        call(MEMBER, auto(18_000));
        long first = assignment(FIRST);
        assertLocksUsersFirst(FIRST, prepared(FIRST, post(ASSIGNMENTS + "/{id}/decline", first)), 200);
        long second = assignment(SECOND);
        assertLocksUsersFirst(SECOND, prepared(SECOND, post(ASSIGNMENTS + "/{id}/accept", second)), 200);
    }

    /** 토큰을 만들 때도 세션 저장이 사용자 행을 잠그므로, 사용자를 잡아 두기 전에 만든다. */
    private Request prepared(String email, MockHttpServletRequestBuilder request) {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken(email));
        return () -> perform(request);
    }

    private void assertLocksUsersFirst(String trainer, Request operation, int expected) {
        var response = transaction.execute(status -> {
            lockUser(trainer);
            var running = CompletableFuture.supplyAsync(() -> {
                try {
                    return operation.send().andReturn().getResponse().getStatus();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            assertBlockedBeforeRows();
            return running;
        });
        assertThat(response.orTimeout(10, TimeUnit.SECONDS).join()).isEqualTo(expected);
    }

    private void assertSchedulerLocksUsersFirst(String trainer, Runnable makeDue, String table, long id,
                                                String result) {
        transaction.executeWithoutResult(status -> {
            lockUser(trainer);
            // 다른 연결에서 바꿔야 스케줄러에게 보인다.
            CompletableFuture.runAsync(makeDue).orTimeout(10, TimeUnit.SECONDS).join();
            assertBlockedBeforeRows();
        });
        awaitStatus(table, id, result);
    }

    private void lockUser(String email) {
        jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", Long.class, userId(email));
    }

    private void assertBlockedBeforeRows() {
        await().atMost(Duration.ofSeconds(10)).pollInSameThread().until(() -> count("""
                SELECT count(*) FROM pg_stat_activity a
                WHERE pg_backend_pid() = ANY (pg_blocking_pids(a.pid))
                """) > 0);
        assertThat(count("""
                SELECT count(*) FROM pg_locks l WHERE l.locktype = 'advisory' AND l.granted
                  AND pg_backend_pid() = ANY (pg_blocking_pids(l.pid))
                """)).isPositive();
        // 멈춘 쪽이 먼저 잠갔다면 NOWAIT이 실패한다.
        for (String sql : new String[] {"SELECT id FROM feedback_threads FOR UPDATE NOWAIT",
                "SELECT id FROM call_requests FOR UPDATE NOWAIT", "SELECT id FROM call_assignments FOR UPDATE NOWAIT",
                "SELECT id FROM calls FOR UPDATE NOWAIT", "SELECT member_id FROM credit_wallets FOR UPDATE NOWAIT"}) {
            jdbc.queryForList(sql);
        }
    }

    private String entryStatus() {
        return jdbc.queryForObject("SELECT status FROM credit_entries WHERE kind <> 'CHARGE'", String.class);
    }

    private void reset() {
        for (String table : new String[] {"credit_entries", "credit_wallets", "calls", "call_assignments",
                "call_requests", "feedback_messages", "feedback_threads"}) {
            jdbc.update("DELETE FROM " + table);
        }
    }
}
