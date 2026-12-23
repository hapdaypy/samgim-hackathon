package com.samgim.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** docs/api/04-call-request.md의 경계값, 권한, 동시성 */
class CallRequestAuditTest extends AuditSupport {
    private static final int ROUNDS = 5;

    @BeforeEach
    void trainersOnline() {
        jdbc.update("UPDATE trainer_profiles SET is_available = true");
        socket(TRAINER);
        socket(SECOND_TRAINER);
        await().until(() -> connections.onlineUserIds().size() == 2);
    }

    @Test
    void sameMemberStartingAutoMatchingTwiceAtOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanRequests();

            var results = race(() -> submit(MEMBER, auto()), () -> submit(MEMBER, auto()));

            assertThat(results).containsExactlyInAnyOrder("201", "409 REQUEST_ALREADY_OPEN");
        }
    }

    @Test
    void twoMembersMatchingAtOnceGetDifferentTrainers() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanRequests();

            var results = race(() -> submit(MEMBER, auto()), () -> submit(OTHER_MEMBER, auto()));

            assertThat(results).containsExactly("201", "201");
            assertThat(jdbc.queryForList("SELECT trainer_id FROM call_assignments WHERE status = 'PENDING'",
                    Long.class)).containsExactlyInAnyOrder(userId(TRAINER), userId(SECOND_TRAINER));
        }
    }

    @Test
    void trainerCanBeReadyForOnlyOneMemberAtOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanRequests();
            long first = callRequest(MEMBER, direct(TRAINER));
            long second = callRequest(OTHER_MEMBER, direct(TRAINER));

            var results = race(() -> requestAction(TRAINER, first, "ready"),
                    () -> requestAction(TRAINER, second, "ready"));

            assertThat(results).containsExactlyInAnyOrder("200", "409 TRAINER_BUSY");
        }
    }

    @Test
    void acceptingAndDecliningAnAssignmentAtOnceHaveOneWinner() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanRequests();
            callRequest(MEMBER, auto());
            long assignment = pendingAssignment(TRAINER);

            var results = race(() -> assignmentAction(TRAINER, assignment, "accept"),
                    () -> assignmentAction(TRAINER, assignment, "decline"));

            assertThat(results).containsExactlyInAnyOrder("200", "409 INVALID_STATE");
        }
    }

    @Test
    void assignmentAcceptRechecksBusyMemberAndTrainer() throws Exception {
        callRequest(MEMBER, auto());
        long assignment = pendingAssignment(TRAINER);
        insertActiveCall(MEMBER, SECOND_TRAINER);
        assertError(assignmentAction(TRAINER, assignment, "accept"), 409, "CALL_ALREADY_ACTIVE");

        jdbc.update("UPDATE calls SET status = 'ENDED'");
        insertActiveCall(OTHER_MEMBER, TRAINER);
        assertError(assignmentAction(TRAINER, assignment, "accept"), 409, "TRAINER_BUSY");
    }

    @Test
    void deadlinesAreCheckedEvenBeforeTheSchedulerRuns() throws Exception {
        long auto = callRequest(MEMBER, auto());
        long assignment = pendingAssignment(TRAINER);
        jdbc.update("UPDATE call_assignments SET expires_at = now() - interval '1 millisecond' WHERE id = ?",
                assignment);
        assertError(assignmentAction(TRAINER, assignment, "accept"), 409, "INVALID_STATE");
        requestAction(MEMBER, auto, "cancel");

        long direct = callRequest(OTHER_MEMBER, direct(SECOND_TRAINER));
        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 millisecond' WHERE id = ?", direct);
        assertError(requestAction(SECOND_TRAINER, direct, "ready"), 409, "INVALID_STATE");
    }

    @Test
    void readyMemberCanStillAcceptAfterSevenDaysWithinTheFiveMinutes() throws Exception {
        long id = callRequest(MEMBER, direct(TRAINER));
        requestAction(TRAINER, id, "ready").andExpect(status().isOk());
        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?", id);

        requestAction(MEMBER, id, "accept").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    @Test
    void finishedRequestsCannotChangeAndCanBeMadeAgain() throws Exception {
        long id = callRequest(MEMBER, direct(TRAINER));
        requestAction(TRAINER, id, "decline").andExpect(status().isOk());

        for (String action : new String[] {"ready", "decline"}) {
            assertError(requestAction(TRAINER, id, action), 409, "INVALID_STATE");
        }
        for (String action : new String[] {"cancel", "accept"}) {
            assertError(requestAction(MEMBER, id, action), 409, "INVALID_STATE");
        }
        callRequest(MEMBER, direct(TRAINER));
    }

    @Test
    void acceptBeforeTheTrainerIsReadyIs409() throws Exception {
        long id = callRequest(MEMBER, direct(TRAINER));

        assertError(requestAction(MEMBER, id, "accept"), 409, "INVALID_STATE");
    }

    @Test
    void messageOfExactly500CharactersIsAccepted() throws Exception {
        submit(MEMBER, direct(TRAINER).put("message", "😀".repeat(500))).andExpect(status().isCreated());
    }

    @Test
    void anonymousRequestsAreUnauthorized() throws Exception {
        assertError(perform(get(REQUESTS)), 401, "UNAUTHORIZED");
        assertError(perform(get(PREFIX + "/trainers/me/requests")), 401, "UNAUTHORIZED");
    }

    private void cleanRequests() {
        for (String table : new String[] {"calls", "call_assignments", "call_requests"}) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private void insertActiveCall(String member, String trainer) {
        long request = jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at)
                VALUES (?, ?, 'DIRECT', 'ACCEPTED', now(), now()) RETURNING id
                """, Long.class, userId(member), userId(trainer));
        jdbc.update("""
                INSERT INTO calls (call_request_id, member_id, trainer_id, status, created_at)
                VALUES (?, ?, ?, 'CONNECTING', now())
                """, request, userId(member), userId(trainer));
    }
}
