package com.samgim.admin;

import com.samgim.trainer.ApprovalStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminTrainerIntegrationTest extends AdminTestSupport {
    private String code(String trainer) {
        return jdbc.queryForObject("SELECT application_code FROM trainer_profiles WHERE user_id = ?", String.class,
                userId(trainer));
    }

    private org.springframework.test.web.servlet.ResultActions decide(String admin, String trainer, String action,
                                                                      String reason, String expected)
            throws Exception {
        return adminPost(admin, "/admin/trainers/{id}/approval", """
                {"action": "%s", "reason": %s, "expectedStatus": "%s"}
                """.formatted(action, reason == null ? "null" : "\"" + reason + "\"", expected), userId(trainer));
    }

    @Test
    void listAndDetailHaveTheSameShape() throws Exception {
        String admin = createAdmin();
        String trainer = createTrainer(ApprovalStatus.PENDING);
        suspend(trainer, null);

        var listed = body(adminGet(admin, "/admin/trainers?applicationCode=" + code(trainer)));
        var detail = body(adminGet(admin, "/admin/trainers/{id}", userId(trainer)));

        assertThat(listed.get("items").size()).isEqualTo(1);
        assertThat(listed.at("/items/0")).isEqualTo(detail);
        assertThat(detail.propertyNames()).containsExactlyInAnyOrder("id", "name", "applicationCode",
                "approvalStatus", "rejectionReason", "accountStatus", "certification", "createdAt",
                "approvalUpdatedAt");
        assertThat(detail.get("accountStatus").asString()).isEqualTo("SUSPENDED");
        assertThat(detail.get("approvalUpdatedAt").isNull()).isTrue();
    }

    @Test
    void filtersCombineAndCursorIsBoundToThem() throws Exception {
        String admin = createAdmin();
        String trainer = createTrainer(ApprovalStatus.PENDING);
        createTrainer(ApprovalStatus.PENDING);
        adminGet(admin, "/admin/trainers?approvalStatus=APPROVED&applicationCode=" + code(trainer))
                .andExpect(jsonPath("$.items").isEmpty());
        adminGet(admin, "/admin/trainers?applicationCode=NOSUCHCODE").andExpect(jsonPath("$.items").isEmpty());

        var first = body(adminGet(admin, "/admin/trainers?approvalStatus=PENDING&size=1"));
        String cursor = first.get("nextCursor").asString();
        var second = body(adminGet(admin, "/admin/trainers?approvalStatus=PENDING&size=1&cursor=" + cursor));
        assertThat(second.at("/items/0/id").asLong()).isNotEqualTo(first.at("/items/0/id").asLong());
        assertError(adminGet(admin, "/admin/trainers?approvalStatus=APPROVED&cursor=" + cursor), 400, "INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"approvalStatus=NOPE", "cursor=abc", "size=0", "size=51"})
    void badQueryIs400(String query) throws Exception {
        assertError(adminGet(createAdmin(), "/admin/trainers?" + query), 400, "INVALID_INPUT");
    }

    @Test
    void membersAndUnknownIdsAre404() throws Exception {
        String admin = createAdmin();
        assertError(adminGet(admin, "/admin/trainers/{id}", userId(createMember())), 404, "NOT_FOUND");
        assertError(adminGet(admin, "/admin/trainers/999999999"), 404, "NOT_FOUND");
        assertError(adminPost(admin, "/admin/trainers/999999999/approval",
                "{\"action\":\"APPROVE\",\"reason\":null,\"expectedStatus\":\"PENDING\"}"), 404, "NOT_FOUND");
    }

    @Test
    void allowedTransitionsRecordWhoAndWhen() throws Exception {
        String admin = createAdmin();
        String trainer = createTrainer(ApprovalStatus.PENDING);

        decide(admin, trainer, "REJECT", "  서류가 흐려요  ", "PENDING").andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("서류가 흐려요"));
        decide(admin, trainer, "APPROVE", null, "REJECTED").andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.approvalUpdatedAt").isNotEmpty());
        decide(admin, trainer, "REVOKE", "자격 만료", "APPROVED").andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("REJECTED"));
        String other = createTrainer(ApprovalStatus.PENDING);
        decide(admin, other, "APPROVE", null, "PENDING").andExpect(status().isOk());

        assertThat(count("SELECT count(*) FROM trainer_profiles WHERE user_id = ? AND approval_updated_by = ?",
                userId(trainer), userId(admin))).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT action || ':' || before_state || '>' || after_state FROM admin_audit_logs
                WHERE target_type = 'USER' AND target_id = ? ORDER BY id
                """, String.class, userId(trainer))).containsExactly("TRAINER_REJECT:PENDING>REJECTED",
                "TRAINER_APPROVE:REJECTED>APPROVED", "TRAINER_REVOKE:APPROVED>REJECTED");
    }

    @ParameterizedTest
    @CsvSource({"APPROVED, APPROVE", "APPROVED, REJECT", "REJECTED, REJECT", "PENDING, REVOKE", "REJECTED, REVOKE"})
    void otherTransitionsAre409AndLeaveNoLog(ApprovalStatus current, String action) throws Exception {
        String trainer = createTrainer(current);
        String reason = action.equals("APPROVE") ? null : "사유";

        assertError(decide(createAdmin(), trainer, action, reason, current.name()), 409, "INVALID_STATE");

        assertThat(count("SELECT count(*) FROM admin_audit_logs WHERE target_id = ? AND target_type = 'USER'",
                userId(trainer))).isZero();
    }

    @Test
    void expectedStatusMustMatch() throws Exception {
        String admin = createAdmin();
        String trainer = createTrainer(ApprovalStatus.PENDING);
        assertError(decide(admin, trainer, "APPROVE", null, "REJECTED"), 409, "INVALID_STATE");
        assertError(adminPost(admin, "/admin/trainers/{id}/approval", "{\"action\":\"APPROVE\",\"reason\":null}",
                userId(trainer)), 400, "INVALID_INPUT");
    }

    @Test
    void reasonRules() throws Exception {
        String admin = createAdmin();
        String trainer = createTrainer(ApprovalStatus.PENDING);
        assertError(decide(admin, trainer, "REJECT", null, "PENDING"), 400, "INVALID_INPUT");
        assertError(decide(admin, trainer, "REJECT", "   ", "PENDING"), 400, "INVALID_INPUT");
        assertError(decide(admin, trainer, "REJECT", "a".repeat(501), "PENDING"), 400, "INVALID_INPUT");
        assertError(decide(admin, trainer, "APPROVE", "좋아요", "PENDING"), 400, "INVALID_INPUT");
        setApproval(trainer, ApprovalStatus.APPROVED);
        assertError(decide(admin, trainer, "REVOKE", null, "APPROVED"), 400, "INVALID_INPUT");
        decide(admin, trainer, "REVOKE", "a".repeat(500), "APPROVED").andExpect(status().isOk());
    }

    @Test
    void onlyOneOfTwoConcurrentDecisionsWins() throws Exception {
        String trainer = createTrainer(ApprovalStatus.PENDING);
        String first = createAdmin();
        String second = createAdmin();

        var statuses = together(
                () -> decide(first, trainer, "APPROVE", null, "PENDING").andReturn().getResponse().getStatus(),
                () -> decide(second, trainer, "REJECT", "사유", "PENDING").andReturn().getResponse().getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(count("SELECT count(*) FROM admin_audit_logs WHERE target_id = ? AND target_type = 'USER'",
                userId(trainer))).isEqualTo(1);
    }

    @Test
    void approvalCanChangeWhileSuspended() throws Exception {
        String trainer = createTrainer(ApprovalStatus.PENDING);
        suspend(trainer, null);

        decide(createAdmin(), trainer, "APPROVE", null, "PENDING")
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.accountStatus").value("SUSPENDED"));
    }

    @Test
    void revokeKeepsSessionsAndTurnsAvailabilityOff() throws Exception {
        String trainer = createTrainer();
        jdbc.update("UPDATE trainer_profiles SET is_available = true WHERE user_id = ?", userId(trainer));
        String token = accessToken(trainer);

        decide(createAdmin(), trainer, "REVOKE", "사유", "APPROVED").andExpect(status().isOk());

        perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(PREFIX + "/trainers/me")
                .header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT is_available FROM trainer_profiles WHERE user_id = ?", Boolean.class,
                userId(trainer))).isFalse();
    }
}
