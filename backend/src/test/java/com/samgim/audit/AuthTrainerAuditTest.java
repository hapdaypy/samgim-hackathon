package com.samgim.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** docs/api/01-auth-trainer.md */
class AuthTrainerAuditTest extends AuditSupport {
    @Test
    void passwordOfExactly72BytesIsCheckedAnd73IsRejected() throws Exception {
        assertError(login(MEMBER, "a".repeat(72)), 401, "INVALID_CREDENTIALS");
        assertError(login(MEMBER, "a".repeat(73)), 400, "INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "true"})
    void nonStringPasswordIsBadRequest(String value) throws Exception {
        assertError(login(MEMBER, mapper.readTree(value)), 400, "INVALID_INPUT");
    }

    @Test
    void trainerCanSwitchDuringACallAndItAppliesAfterwards() throws Exception {
        socket(TRAINER);
        long call = call(MEMBER, TRAINER);

        api(TRAINER, json(put(PREFIX + "/trainers/me/availability"), "{\"available\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.callStatus").value("BUSY"));
        api(MEMBER, post(CALLS + "/{id}/end", call)).andExpect(status().isOk());

        api(MEMBER, get(PREFIX + "/trainers/{id}", userId(TRAINER)))
                .andExpect(jsonPath("$.callStatus").value("OFFLINE"));
    }

    @Test
    void trainerListRequiresALogin() throws Exception {
        assertError(perform(get(PREFIX + "/trainers")), 401, "UNAUTHORIZED");
        assertError(perform(get(PREFIX + "/trainers/{id}", userId(TRAINER))), 401, "UNAUTHORIZED");
    }
}
