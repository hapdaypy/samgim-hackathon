package com.samgim.admin;

import java.util.ArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportIntegrationTest extends AdminTestSupport {
    private ResultActions send(String reporter, Object targetId, Object threadId, Object callId, String reason,
                               String description) throws Exception {
        return as(reporter, json(post(PREFIX + "/reports"), """
                {"targetUserId": %s, "threadId": %s, "callId": %s, "reason": "%s", "description": %s}
                """.formatted(targetId, threadId, callId, reason,
                description == null ? "null" : "\"" + description + "\"")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"REQUESTED", "WAITING_ANSWER", "ANSWERED", "CLOSED", "DECLINED", "CANCELED"})
    void bothSidesCanReportAChatInAnyState(String state) throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long threadId = thread(member, trainer, state);

        send(member, userId(trainer), threadId, null, "ABUSE", null).andExpect(status().isCreated());
        send(trainer, userId(member), threadId, null, "ABUSE", null).andExpect(status().isCreated());
    }

    @Test
    void onlyConnectedCallsCanBeReported() throws Exception {
        String member = createMember();
        String trainer = createTrainer();

        send(member, userId(trainer), null, call(member, trainer, true), "ABUSE", null)
                .andExpect(status().isCreated());
        assertError(send(member, userId(trainer), null, call(member, trainer, false), "ABUSE", null), 409,
                "REPORT_NOT_ALLOWED");
    }

    @Test
    void sourceMustBeExactlyOnePositiveId() throws Exception {
        String member = createMember();
        long target = userId(createTrainer());
        assertError(send(member, target, 1, 1, "ABUSE", null), 400, "INVALID_INPUT");
        assertError(send(member, target, null, null, "ABUSE", null), 400, "INVALID_INPUT");
        assertError(send(member, target, 0, null, "ABUSE", null), 400, "INVALID_INPUT");
        assertError(send(member, target, null, -1, "ABUSE", null), 400, "INVALID_INPUT");
        assertError(send(member, target, "\"1\"", null, "ABUSE", null), 400, "INVALID_INPUT");
        assertError(send(member, "null", 1, null, "ABUSE", null), 400, "INVALID_INPUT");
        assertError(send(member, target, 1, null, "NOPE", null), 400, "INVALID_INPUT");
    }

    @Test
    void strangersAndWrongTargetsAre404() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        String stranger = createMember();
        long threadId = thread(member, trainer, "CLOSED");
        long callId = call(member, trainer, true);

        assertError(send(stranger, userId(trainer), threadId, null, "ABUSE", null), 404, "NOT_FOUND");
        assertError(send(stranger, userId(trainer), null, callId, "ABUSE", null), 404, "NOT_FOUND");
        assertError(send(member, userId(stranger), threadId, null, "ABUSE", null), 404, "NOT_FOUND");
        assertError(send(member, userId(member), threadId, null, "ABUSE", null), 404, "NOT_FOUND");
        assertError(send(member, 999999999, threadId, null, "ABUSE", null), 404, "NOT_FOUND");
        assertError(send(member, userId(trainer), 999999999, null, "ABUSE", null), 404, "NOT_FOUND");
    }

    @Test
    void descriptionRules() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long target = userId(trainer);

        assertError(send(member, target, thread(member, trainer, "CLOSED"), null, "OTHER", "   "), 400,
                "INVALID_INPUT");
        assertError(send(member, target, thread(member, trainer, "CLOSED"), null, "ABUSE", "a".repeat(2001)), 400,
                "INVALID_INPUT");
        send(member, target, thread(member, trainer, "CLOSED"), null, "OTHER", "  " + "a".repeat(2000) + "  ")
                .andExpect(status().isCreated());
        long blank = thread(member, trainer, "CLOSED");
        send(member, target, blank, null, "ABUSE", "   ").andExpect(status().isCreated());
        assertThat(count("SELECT count(*) FROM reports WHERE thread_id = ? AND description IS NULL", blank))
                .isEqualTo(1);
    }

    @Test
    void trainerOnlyReasons() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        for (String reason : new String[] {"FALSE_CREDENTIAL", "NO_SERVICE"}) {
            long threadId = thread(member, trainer, "CLOSED");
            assertError(send(trainer, userId(member), threadId, null, reason, null), 400, "INVALID_INPUT");
            send(member, userId(trainer), threadId, null, reason, null).andExpect(status().isCreated());
        }
        for (String reason : new String[] {"OFF_PLATFORM", "UNRELATED_MEDIA", "SEXUAL_HARASSMENT"}) {
            long threadId = thread(member, trainer, "CLOSED");
            send(trainer, userId(member), threadId, null, reason, null).andExpect(status().isCreated());
            send(member, userId(trainer), threadId, null, reason, null).andExpect(status().isCreated());
        }
    }

    @Test
    void resendingReturnsTheSameReportEvenAfterResolving() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long threadId = thread(member, trainer, "CLOSED");
        long target = userId(trainer);
        var created = body(send(member, target, threadId, null, "ABUSE", "욕설"));

        var again = send(member, target, threadId, null, "ABUSE", " 욕설 ").andExpect(status().isOk());
        assertThat(body(again)).isEqualTo(created);
        assertError(send(member, target, threadId, null, "OTHER", "욕설"), 409, "REPORT_ALREADY_EXISTS");
        assertError(send(member, target, threadId, null, "ABUSE", null), 409, "REPORT_ALREADY_EXISTS");

        adminPost(createAdmin(), "/admin/reports/{id}/resolve", "{\"action\":\"DISMISS\",\"reason\":\"a\"}",
                created.get("id").asLong()).andExpect(status().isOk());
        send(member, target, threadId, null, "ABUSE", "욕설").andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status")
                        .value("RESOLVED"));
        assertError(send(member, target, threadId, null, "OTHER", "다름"), 409, "REPORT_ALREADY_EXISTS");
    }

    @Test
    void concurrentSameReportsMakeOneRow() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long threadId = thread(member, trainer, "CLOSED");
        long target = userId(trainer);
        for (int round = 0; round < 3; round++) {
            var statuses = new ArrayList<>(together(
                    () -> send(member, target, threadId, null, "ABUSE", null).andReturn().getResponse().getStatus(),
                    () -> send(member, target, threadId, null, "ABUSE", null).andReturn().getResponse().getStatus()));
            assertThat(statuses).containsExactlyInAnyOrder(201, 200);
            assertThat(count("SELECT count(*) FROM reports WHERE thread_id = ?", threadId)).isEqualTo(1);
            jdbc.update("DELETE FROM reports WHERE thread_id = ?", threadId);
        }
    }

    @Test
    void otherSourcesAreSeparateAndAdminsCannotReport() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long target = userId(trainer);

        send(member, target, thread(member, trainer, "CLOSED"), null, "ABUSE", null).andExpect(status().isCreated());
        send(member, target, thread(member, trainer, "CLOSED"), null, "ABUSE", null).andExpect(status().isCreated());
        send(member, target, null, call(member, trainer, true), "ABUSE", null).andExpect(status().isCreated());
        assertError(send(createAdmin(), target, 1, null, "ABUSE", null), 403, "FORBIDDEN");
    }
}
