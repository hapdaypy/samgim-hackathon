package com.samgim.withdraw;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 탈퇴할 때의 신고와 감사 로그. */
class WithdrawReportIntegrationTest extends WithdrawTestSupport {
    private long report(String reporter, String target, Long threadId, Long callId) throws Exception {
        return body(as(reporter, json(post(PREFIX + "/reports"), """
                {"targetUserId": %d, "threadId": %s, "callId": %s, "reason": "ABUSE", "description": "욕설"}
                """.formatted(userId(target), threadId, callId))).andExpect(status().isCreated())).get("id").asLong();
    }

    private long reports(long id) {
        return number("SELECT count(*) FROM reports WHERE id = ?", id);
    }

    private long logs(String type, long id) {
        return number("SELECT count(*) FROM admin_audit_logs WHERE target_type = ? AND target_id = ?", type, id);
    }

    private void log(String admin, String type, long id) {
        jdbc.update("""
                INSERT INTO admin_audit_logs (actor_id, action, target_type, target_id, result, created_at)
                VALUES (?, 'TEST', ?, ?, 'SUCCESS', now())
                """, userId(admin), type, id);
    }

    @Test
    void removesReportsIWroteIncludingRetainedOnes() throws Exception {
        String trainer = trainer();
        String member = member();
        long id = report(member, trainer, thread(member, trainer), null);
        withdraw(trainer).andExpect(status().isNoContent());
        assertThat(reports(id)).isOne();

        withdraw(member).andExpect(status().isNoContent());
        assertThat(reports(id)).isZero();
    }

    @Test
    void keepsOpenReportsWithACopyAndRemovesResolvedOnesAndLogs() throws Exception {
        String admin = createAdmin();
        String trainer = trainer();
        String member = member();
        long videoId = video(member);
        long threadId = thread(member, trainer, videoId, analysis(member));
        answer(trainer, threadId);
        long callId = call(member, trainer);
        as(member, post(PREFIX + "/calls/{id}/end", callId)).andExpect(status().isOk());
        jdbc.update("UPDATE calls SET connected_at = created_at WHERE id = ?", callId);
        long chat = report(member, trainer, threadId, null);
        long calls = report(member, trainer, null, callId);
        String other = member();
        long resolved = report(other, trainer, thread(other, trainer), null);
        as(admin, json(post(PREFIX + "/admin/reports/{id}/resolve", resolved),
                "{\"action\": \"DISMISS\", \"reason\": \"근거 없음\"}")).andExpect(status().isOk());
        long trainerId = userId(trainer);
        log(admin, "USER", trainerId);
        log(admin, "REPORT", resolved);

        withdraw(trainer).andExpect(status().isNoContent());

        assertThat(reports(resolved)).isZero();
        assertThat(logs("REPORT", resolved)).isZero();
        assertThat(logs("USER", trainerId)).isZero();
        assertNoRowsFor(trainerId);
        var detail = body(as(admin, get(PREFIX + "/admin/reports/{id}", chat)).andExpect(status().isOk()));
        assertThat(detail.at("/target/id").isNull()).isTrue();
        assertThat(detail.at("/target/accountStatus").asString()).isEqualTo("WITHDRAWN");
        assertThat(detail.get("threadId").isNull()).isTrue();
        var messages = body(as(admin, get(PREFIX + "/admin/reports/{id}/messages", chat))
                .andExpect(status().isOk()));
        assertThat(messages.get("items").size()).isEqualTo(2);
        var first = messages.get("items").get(1);
        assertThat(first.get("text").asString()).isEqualTo("질문");
        assertThat(first.at("/video/fileName").asString()).isEqualTo("squat.mp4");
        assertThat(first.at("/video/url").isNull()).isTrue();
        assertThat(first.at("/video/id").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT evidence::text FROM reports WHERE id = ?", String.class, chat))
                .doesNotContain("analysis", "pain", "overall");
        var call = body(as(admin, get(PREFIX + "/admin/reports/{id}", calls)).andExpect(status().isOk()));
        assertThat(call.at("/call/id").isNull()).isTrue();
        assertThat(call.at("/call/connectedAt").isNull()).isFalse();
        assertThat(call.at("/call/endedAt").isNull()).isFalse();
    }

    @Test
    void reportOfACallInProgressKeepsItsEndTime() throws Exception {
        String admin = createAdmin();
        String trainer = trainer();
        String member = member();
        long callId = call(member, trainer);
        jdbc.update("UPDATE calls SET status = 'IN_PROGRESS', connected_at = created_at WHERE id = ?", callId);
        long id = report(member, trainer, null, callId);

        withdraw(trainer).andExpect(status().isNoContent());

        var detail = body(as(admin, get(PREFIX + "/admin/reports/{id}", id)).andExpect(status().isOk()));
        assertThat(detail.at("/call/connectedAt").isNull()).isFalse();
        assertThat(detail.at("/call/endedAt").isNull()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DISMISS", "SUSPEND", "WARN"})
    void resolvesARetainedReport(String action) throws Exception {
        String admin = createAdmin();
        String trainer = trainer();
        String member = member();
        long id = report(member, trainer, thread(member, trainer), null);
        withdraw(trainer).andExpect(status().isNoContent());

        var response = as(admin, json(post(PREFIX + "/admin/reports/{id}/resolve", id),
                "{\"action\": \"%s\", \"reason\": \"확인\"%s}"
                        .formatted(action, action.equals("SUSPEND") ? ", \"days\": 7" : "")));

        if (action.equals("WARN")) {
            assertError(response, 409, "INVALID_STATE");
            assertThat(reports(id)).isOne();
            return;
        }
        response.andExpect(status().isOk());
        assertThat(reports(id)).isZero();
        assertThat(number("SELECT count(*) FROM signup_bans")).isEqualTo(action.equals("SUSPEND") ? 1 : 0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mutualReportsSurviveBothWithdrawals(boolean memberFirst) throws Exception {
        String trainer = trainer();
        String member = member();
        long threadId = thread(member, trainer);
        long byMember = report(member, trainer, threadId, null);
        long byTrainer = report(trainer, member, threadId, null);

        withdraw(memberFirst ? member : trainer).andExpect(status().isNoContent());
        // 탈퇴한 사람이 쓴 신고는 지워지고, 그 사람이 당한 신고는 남는다.
        assertThat(reports(memberFirst ? byMember : byTrainer)).isZero();
        assertThat(reports(memberFirst ? byTrainer : byMember)).isOne();

        withdraw(memberFirst ? trainer : member).andExpect(status().isNoContent());
        assertThat(number("SELECT count(*) FROM reports")).isZero();
    }
}
