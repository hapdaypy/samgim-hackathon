package com.samgim.audit;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** docs/api/05-call.md */
class CallAuditTest extends AuditSupport {
    @Test
    void connectingJustBeforeThirtySecondsStillSucceeds() throws Exception {
        var member = socket(MEMBER);
        var trainer = socket(TRAINER);
        long call = call(MEMBER, TRAINER);
        jdbc.update("UPDATE calls SET created_at = now() - interval '25 seconds' WHERE id = ?", call);

        member.send("CALL_CONNECTED", Map.of("callId", call));
        trainer.send("CALL_CONNECTED", Map.of("callId", call));

        member.await("CALL_UPDATED", data -> data.get("status").asString().equals("IN_PROGRESS"));
    }

    @Test
    void endingAFailedCallReturnsItUnchanged() throws Exception {
        long call = call(MEMBER, TRAINER);
        var failed = body(api(MEMBER, post(CALLS + "/{id}/end", call)).andExpect(status().isOk()));

        var again = body(api(TRAINER, post(CALLS + "/{id}/end", call)).andExpect(status().isOk()));

        assertThat(again).isEqualTo(failed);
        assertThat(again.get("status").asString()).isEqualTo("FAILED");
        assertError(api(MEMBER, get(CALLS + "/{id}/ice-servers", call)), 409, "CALL_ENDED");
        api(MEMBER, get(CALLS)).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void databaseRefusesASecondActiveCall() throws Exception {
        call(MEMBER, TRAINER);
        for (var pair : new String[][] {{MEMBER, SECOND_TRAINER}, {OTHER_MEMBER, TRAINER}}) {
            long request = jdbc.queryForObject("""
                    INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at)
                    VALUES (?, ?, 'DIRECT', 'ACCEPTED', now(), now()) RETURNING id
                    """, Long.class, userId(pair[0]), userId(pair[1]));

            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO calls (call_request_id, member_id, trainer_id, status, created_at)
                    VALUES (?, ?, ?, 'CONNECTING', now())
                    """, request, userId(pair[0]), userId(pair[1])))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void anonymousCannotReadOrEndCalls() throws Exception {
        assertError(perform(get(CALLS)), 401, "UNAUTHORIZED");
        assertError(perform(post(CALLS + "/{id}/end", 1)), 401, "UNAUTHORIZED");
    }
}
