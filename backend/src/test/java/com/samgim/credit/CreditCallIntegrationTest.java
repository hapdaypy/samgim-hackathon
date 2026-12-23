package com.samgim.credit;

import java.util.List;
import java.util.UUID;

import com.samgim.trainer.ApprovalStatus;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CreditCallIntegrationTest extends CreditTestSupport {
    private static final String MINE = "CALL_REQUEST_UPDATED";

    @Test
    void requiresClientRequestIdAndCredits() throws Exception {
        for (ObjectNode body : List.of(direct(FIRST, 0).without("clientRequestId"),
                direct(FIRST, 0).put("clientRequestId", "abc"), direct(FIRST, 0).put("clientRequestId", "1-2-3-4-5"),
                direct(FIRST, 0).put("clientRequestId", 1), direct(FIRST, 0).without("credits"),
                direct(FIRST, -1), auto(-1), auto(1_000_001), direct(FIRST, 0).put("credits", "0"),
                auto(0).put("credits", 1.5))) {
            assertError(submit(MEMBER, body), 400, "INVALID_INPUT");
        }
        assertThat(count("SELECT count(*) FROM call_requests")).isZero();
        submit(MEMBER, auto(1_000_000).put("credits", 0)).andExpect(status().isCreated());
        submit(OTHER, auto(1_000_000)).andExpect(status().isCreated());
    }

    @Test
    void directCallChecksPriceAndBalance() throws Exception {
        price(FIRST, null);
        assertError(submit(MEMBER, direct(FIRST, 18_000)), 409, "PRICE_NOT_SET");
        price(FIRST, 18_000);
        assertError(submit(MEMBER, direct(FIRST, 17_000)), 409, "PRICE_CHANGED");
        assertError(submit(MEMBER, direct(FIRST, 18_000)), 409, "NOT_ENOUGH_CREDIT");
        assertThat(count("SELECT count(*) FROM call_requests")).isZero();
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();

        call(MEMBER, direct(THIRD, 0));
        assertError(submit(MEMBER, direct(THIRD, 1_000)), 409, "REQUEST_ALREADY_OPEN");
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();
    }

    @Test
    void directCallIsHeldUntilItConnects() throws Exception {
        grant(MEMBER, 18_000);
        var member = connect(MEMBER);
        var trainer = connect(FIRST);
        var created = body(submit(MEMBER, direct(FIRST, 18_000)).andExpect(status().isCreated()));
        assertPayment(created, 18_000, "HELD");
        assertThat(balance(MEMBER)).isZero();
        long id = created.get("id").asLong();

        long callId = startDirect(MEMBER, FIRST, id);
        assertPayment(request(MEMBER, id), 18_000, "HELD");
        assertThat(pendingEarnings(FIRST)).isZero();

        connectCall(callId, member, trainer);

        member.await(MINE, data -> data.get("status").asString().equals("ACCEPTED")
                && data.get("payment").get("status").asString().equals("DONE"));
        assertThat(trainer.await("EARNINGS_UPDATED").toString()).isEqualTo("{\"total\":18000,\"pending\":0}");
        // 연결한 뒤 바로 끊어도 돌려주지 않는다.
        ok(MEMBER, PREFIX + "/calls/{id}/end", callId);
        assertPayment(request(MEMBER, id), 18_000, "DONE");
        assertThat(balance(MEMBER)).isZero();
        assertThat(earned(FIRST)).isEqualTo(18_000);
    }

    @Test
    void callsThatNeverConnectAreRefunded() throws Exception {
        grant(MEMBER, 18_000);
        var member = connect(MEMBER);

        long declined = call(MEMBER, direct(FIRST, 18_000));
        ok(FIRST, REQUESTS + "/{id}/decline", declined);
        assertRefunded(declined);

        long canceled = call(MEMBER, direct(FIRST, 18_000));
        assertPayment(ok(MEMBER, REQUESTS + "/{id}/cancel", canceled), 18_000, "REFUNDED");
        assertRefunded(canceled);

        long expired = call(MEMBER, direct(FIRST, 18_000));
        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?", expired);
        awaitStatus("call_requests", expired, "EXPIRED");
        assertRefunded(expired);

        for (boolean timeout : List.of(true, false)) {
            long id = call(MEMBER, direct(FIRST, 18_000));
            long callId = startDirect(MEMBER, FIRST, id);
            if (timeout) {
                jdbc.update("UPDATE calls SET created_at = now() - interval '31 seconds' WHERE id = ?", callId);
                awaitStatus("calls", callId, "FAILED");
            } else {
                ok(FIRST, PREFIX + "/calls/{id}/end", callId);
            }
            member.await(MINE, data -> data.get("id").asLong() == id
                    && data.get("status").asString().equals("ACCEPTED")
                    && data.get("payment").get("status").asString().equals("REFUNDED"));
            assertRefunded(id);
        }
        assertThat(earned(FIRST)).isZero();
    }

    @Test
    void unansweredReadyKeepsTheCreditsHeld() throws Exception {
        grant(MEMBER, 18_000);
        long id = call(MEMBER, direct(FIRST, 18_000));
        ok(FIRST, REQUESTS + "/{id}/ready", id);

        jdbc.update("UPDATE call_requests SET ready_expires_at = now() - interval '1 second' WHERE id = ?", id);
        awaitStatus("call_requests", id, "WAITING");

        assertPayment(request(MEMBER, id), 18_000, "HELD");
        assertThat(balance(MEMBER)).isZero();
    }

    @Test
    void sameClientRequestIdReturnsTheFirstRequest() throws Exception {
        grant(MEMBER, 18_000);
        var body = direct(FIRST, 18_000).put("message", "봐주세요.");
        long id = call(MEMBER, body);
        price(FIRST, 30_000);

        var again = body(submit(MEMBER, body).andExpect(status().isOk()));
        assertThat(again.get("id").asLong()).isEqualTo(id);
        ok(MEMBER, REQUESTS + "/{id}/cancel", id);
        assertPayment(body(submit(MEMBER, body).andExpect(status().isOk())), 18_000, "REFUNDED");
        assertThat(count("SELECT count(*) FROM call_requests")).isEqualTo(1);
        assertThat(balance(MEMBER)).isEqualTo(18_000);

        long analysis = jdbc.queryForObject("""
                INSERT INTO analyses (user_id, exercise, rep_count, analyzer_version, overall_level, feedback_source,
                                      feedback_summary, feedback_tips, created_at)
                VALUES (?, 'SQUAT', 3, '1', 'SLIGHT', 'TEMPLATE', '요약', '[]', now()) RETURNING id
                """, Long.class, userId(MEMBER));
        var changes = List.of(body.deepCopy().put("trainerId", userId(SECOND)), body.deepCopy().put("credits", 30_000),
                body.deepCopy().put("analysisId", analysis), body.deepCopy().put("message", "다른 말"),
                body.deepCopy().put("mode", "AUTO").without("trainerId"));
        for (var changed : changes) {
            assertError(submit(MEMBER, (ObjectNode) changed), 400, "INVALID_INPUT");
        }
        var automatic = auto(0).put("exercise", "SQUAT");
        submit(MEMBER, automatic).andExpect(status().isCreated());
        submit(MEMBER, automatic).andExpect(status().isOk());
        assertError(submit(MEMBER, automatic.deepCopy().put("exercise", "DEADLIFT")), 400, "INVALID_INPUT");
    }

    @Test
    void concurrentSameClientRequestIdChargesOnce() throws Exception {
        grant(MEMBER, 50_000);
        grant(OTHER, 18_000);
        for (int round = 0; round < 3; round++) {
            long before = balance(MEMBER);
            var body = direct(SECOND, 16_000);
            assertThat(together(() -> submit(MEMBER, body), () -> submit(MEMBER, body)))
                    .containsExactlyInAnyOrder(200, 201);
            assertThat(balance(MEMBER)).isEqualTo(before - 16_000);
            long id = jdbc.queryForObject("SELECT max(id) FROM call_requests", Long.class);
            ok(MEMBER, REQUESTS + "/{id}/cancel", id);
        }
        String shared = UUID.randomUUID().toString();
        submit(MEMBER, direct(FIRST, 18_000).put("clientRequestId", shared)).andExpect(status().isCreated());
        submit(OTHER, direct(FIRST, 18_000).put("clientRequestId", shared)).andExpect(status().isCreated());
    }

    @Test
    void autoCreditsLimitTheCandidates() throws Exception {
        connect(FIRST);
        connect(SECOND);
        grant(MEMBER, 18_000);
        price(FIRST, 17_000);

        long id = call(MEMBER, auto(16_000));
        assertThat(request(MEMBER, id).get("trainer").get("id").asLong()).isEqualTo(userId(SECOND));
        ok(MEMBER, REQUESTS + "/{id}/cancel", id);

        long equal = call(MEMBER, auto(17_000));
        assertThat(request(MEMBER, equal).get("trainer").get("id").asLong()).isEqualTo(userId(FIRST));
        ok(MEMBER, REQUESTS + "/{id}/cancel", equal);

        price(FIRST, null);
        long unpriced = call(MEMBER, auto(18_000));
        assertThat(request(MEMBER, unpriced).get("trainer").get("id").asLong()).isEqualTo(userId(SECOND));
        assertThat(jdbc.queryForObject("SELECT credits FROM call_assignments WHERE call_request_id = ?",
                Integer.class, unpriced)).isEqualTo(16_000);
    }

    @Test
    void unapprovedAndSuspendedTrainersAreNeverRequestedOrMatched() throws Exception {
        connect(FIRST);
        connect(SECOND);
        connect(THIRD);
        grant(MEMBER, 18_000);
        try {
            // 연결한 뒤에 바꿔야 후보 조건만 확인된다.
            suspend(FIRST, null);
            setApproval(SECOND, ApprovalStatus.REJECTED);
            for (String trainer : List.of(FIRST, SECOND)) {
                int price = trainer.equals(FIRST) ? 18_000 : 16_000;
                assertError(submit(MEMBER, direct(trainer, price)), 404, "NOT_FOUND");
                assertError(createThread(MEMBER, threadBody(trainer, price)), 404, "NOT_FOUND");
            }

            long id = call(MEMBER, auto(18_000));

            assertThat(request(MEMBER, id).get("trainer").get("id").asLong()).isEqualTo(userId(THIRD));
            assertThat(balance(MEMBER)).isZero();
        } finally {
            jdbc.update("""
                    UPDATE users SET account_status = 'ACTIVE', suspended_at = null, suspended_until = null,
                                     suspension_reason = null WHERE email = ?
                    """, FIRST);
            setApproval(SECOND, ApprovalStatus.APPROVED);
        }
    }

    @Test
    void noCandidatesTimesOutWithoutHolding() throws Exception {
        var none = body(submit(MEMBER, auto(18_000)).andExpect(status().isCreated()));

        assertThat(none.get("status").asString()).isEqualTo("TIMED_OUT");
        assertThat(none.get("payment").isNull()).isTrue();
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();
    }

    @Test
    void notEnoughCreditForAutoLeavesNoRequestOrNotice() throws Exception {
        var trainer = connect(FIRST);

        assertError(submit(MEMBER, auto(18_000)), 409, "NOT_ENOUGH_CREDIT");

        assertThat(count("SELECT count(*) FROM call_requests")).isZero();
        assertThat(count("SELECT count(*) FROM call_assignments")).isZero();
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();
        assertNothingSent(trainer, FIRST, "REQUEST_CREATED");
    }

    @Test
    void acceptingACheaperTrainerReturnsTheDifference() throws Exception {
        var member = connect(MEMBER);
        var trainer = connect(SECOND);
        grant(MEMBER, 18_000);
        long id = call(MEMBER, auto(18_000));
        member.await("CREDIT_UPDATED");
        assertPayment(request(MEMBER, id), 18_000, "HELD");
        assertThat(balance(MEMBER)).isZero();
        price(SECOND, 30_000);

        ok(SECOND, ASSIGNMENTS + "/{id}/accept", assignment(SECOND));

        assertThat(member.await("CREDIT_UPDATED").toString()).isEqualTo("{\"balance\":2000}");
        assertPayment(request(MEMBER, id), 16_000, "HELD");
        var entry = read(MEMBER, CREDITS + "/entries").get("items").get(0);
        assertThat(entry.get("credits").asInt()).isEqualTo(16_000);
        assertThat(entry.get("trainer").get("id").asLong()).isEqualTo(userId(SECOND));

        connectCall(callOf(id), member, trainer);

        member.await(MINE, data -> data.get("payment") != null && !data.get("payment").isNull()
                && data.get("payment").get("status").asString().equals("DONE"));
        assertThat(earned(SECOND)).isEqualTo(16_000);
        assertThat(balance(MEMBER)).isEqualTo(2_000);
    }

    @Test
    void failedConnectionReturnsTheReducedAmount() throws Exception {
        connect(SECOND);
        grant(MEMBER, 18_000);
        long id = call(MEMBER, auto(18_000));
        ok(SECOND, ASSIGNMENTS + "/{id}/accept", assignment(SECOND));

        jdbc.update("UPDATE calls SET created_at = now() - interval '31 seconds'");
        awaitStatus("calls", callOf(id), "FAILED");

        assertPayment(request(MEMBER, id), 16_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);
        assertThat(earned(SECOND)).isZero();
    }

    @Test
    void freeTrainerReturnsEverything() throws Exception {
        var member = connect(MEMBER);
        var trainer = connect(THIRD);
        grant(MEMBER, 18_000);
        long id = call(MEMBER, auto(18_000));

        var accepted = ok(THIRD, ASSIGNMENTS + "/{id}/accept", assignment(THIRD));

        assertThat(accepted.get("status").asString()).isEqualTo("ACCEPTED");
        assertPayment(request(MEMBER, id), 18_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);
        connectCall(callOf(id), member, trainer);
        assertPayment(request(MEMBER, id), 18_000, "REFUNDED");
        assertThat(earned(THIRD)).isZero();
    }

    @Test
    void creditsStayHeldWhileMovingToTheNextTrainer() throws Exception {
        connect(FIRST);
        connect(SECOND);
        connect(THIRD);
        price(THIRD, 15_000);
        grant(MEMBER, 18_000);
        long id = call(MEMBER, auto(18_000));
        assertThat(assignedPrice(FIRST)).isEqualTo(18_000);

        ok(FIRST, ASSIGNMENTS + "/{id}/decline", assignment(FIRST));
        assertThat(assignedPrice(SECOND)).isEqualTo(16_000);
        assertPayment(request(MEMBER, id), 18_000, "HELD");

        long second = assignment(SECOND);
        jdbc.update("UPDATE call_assignments SET expires_at = now() - interval '1 second' WHERE id = ?", second);
        awaitStatus("call_assignments", second, "TIMED_OUT");
        assertThat(assignedPrice(THIRD)).isEqualTo(15_000);
        assertPayment(request(MEMBER, id), 18_000, "HELD");
        assertThat(balance(MEMBER)).isZero();

        ok(THIRD, ASSIGNMENTS + "/{id}/decline", assignment(THIRD));
        assertThat(request(MEMBER, id).get("status").asString()).isEqualTo("TIMED_OUT");
        assertPayment(request(MEMBER, id), 18_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);
    }

    @Test
    void zeroCreditsMatchOnlyFreeTrainers() throws Exception {
        connect(FIRST);
        connect(THIRD);

        long id = call(MEMBER, auto(0));

        assertThat(request(MEMBER, id).get("trainer").get("id").asLong()).isEqualTo(userId(THIRD));
        assertThat(request(MEMBER, id).get("payment").isNull()).isTrue();
        ok(THIRD, ASSIGNMENTS + "/{id}/accept", assignment(THIRD));
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();
    }

    @Test
    void acceptingADirectCallRefundsOnlyTheAutoRequest() throws Exception {
        connect(FIRST);
        grant(MEMBER, 50_000);
        long direct = call(MEMBER, direct(SECOND, 16_000));
        ok(SECOND, REQUESTS + "/{id}/ready", direct);
        long automatic = call(MEMBER, auto(18_000));
        assertThat(balance(MEMBER)).isEqualTo(16_000);

        ok(MEMBER, REQUESTS + "/{id}/accept", direct);

        assertPayment(request(MEMBER, automatic), 18_000, "REFUNDED");
        assertPayment(request(MEMBER, direct), 16_000, "HELD");
        assertThat(balance(MEMBER)).isEqualTo(34_000);
    }

    @Test
    void cancelingWhileMatchingRefunds() throws Exception {
        connect(FIRST);
        grant(MEMBER, 18_000);
        long id = call(MEMBER, auto(18_000));

        assertPayment(ok(MEMBER, REQUESTS + "/{id}/cancel", id), 18_000, "REFUNDED");

        assertThat(balance(MEMBER)).isEqualTo(18_000);
    }

    @Test
    void requestsFromBeforeCreditsHaveNoPayment() throws Exception {
        long declined = oldRequest(FIRST);
        long expired = oldRequest(SECOND);

        ok(FIRST, REQUESTS + "/{id}/decline", declined);
        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?", expired);
        awaitStatus("call_requests", expired, "EXPIRED");

        assertThat(request(MEMBER, declined).get("payment").isNull()).isTrue();
        assertThat(request(MEMBER, expired).get("payment").isNull()).isTrue();
        assertThat(count("SELECT count(*) FROM credit_entries")).isZero();
    }

    private long oldRequest(String trainer) {
        return jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at)
                VALUES (?, ?, 'DIRECT', 'WAITING', now(), now() + interval '7 days') RETURNING id
                """, Long.class, userId(MEMBER), userId(trainer));
    }

    private int assignedPrice(String trainer) {
        return jdbc.queryForObject("SELECT credits FROM call_assignments WHERE id = ?", Integer.class,
                assignment(trainer));
    }

    private void assertRefunded(long requestId) throws Exception {
        assertPayment(request(MEMBER, requestId), 18_000, "REFUNDED");
        assertThat(balance(MEMBER)).isEqualTo(18_000);
    }
}
