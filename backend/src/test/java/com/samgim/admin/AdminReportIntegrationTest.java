package com.samgim.admin;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.samgim.auth.SignupBans;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminReportIntegrationTest extends AdminTestSupport {
    private static final String CHAT_EVIDENCE = """
            {"messages": [
              {"id": 5, "senderRole": "MEMBER", "text": "봐 주세요", "videoFileName": "squat.mp4",
               "createdAt": "2026-12-20T05:00:00Z"},
              {"id": 6, "senderRole": "TRAINER", "text": "나쁜 말", "videoFileName": null,
               "createdAt": "2026-12-20T05:01:00Z"}
            ]}
            """;
    private static final String CALL_EVIDENCE = """
            {"call": {"createdAt": "2026-12-20T05:00:00Z", "connectedAt": "2026-12-20T05:00:05Z",
                      "endedAt": "2026-12-20T05:10:00Z"}}
            """;

    @Autowired private SignupBans bans;
    @Autowired private AdminSweeper sweeper;

    private ResultActions resolve(String admin, long reportId, String body) throws Exception {
        return adminPost(admin, "/admin/reports/{id}/resolve", body, reportId);
    }

    @Test
    void detailAndListShapes() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        String trainer = createTrainer();
        long threadId = thread(member, trainer, "CLOSED");
        long reportId = report(member, trainer, threadId);

        var detail = body(adminGet(admin, "/admin/reports/{id}", reportId));

        assertThat(detail.propertyNames()).containsExactlyInAnyOrder("id", "reporter", "target", "threadId", "call",
                "reason", "description", "status", "action", "resolutionReason", "resolvedAt", "createdAt");
        assertThat(detail.get("target").propertyNames()).containsExactlyInAnyOrder("id", "name", "role", "photoUrl",
                "accountStatus", "suspendedUntil", "reportedCount", "reportingCount");
        assertThat(detail.at("/reporter/id").asLong()).isEqualTo(userId(member));
        assertThat(detail.at("/target/id").asLong()).isEqualTo(userId(trainer));
        assertThat(detail.get("call").isNull()).isTrue();
        var listed = body(adminGet(admin, "/admin/reports?targetUserId=" + userId(trainer)));
        assertThat(listed.at("/items/0")).isEqualTo(detail);
    }

    @Test
    void callReportHasOnlyFourCallFields() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long callId = call(member, trainer, true);
        long reportId = body(as(member, json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post(PREFIX + "/reports"), """
                {"targetUserId": %d, "threadId": null, "callId": %d, "reason": "ABUSE"}
                """.formatted(userId(trainer), callId)))).get("id").asLong();
        String admin = createAdmin();

        var detail = body(adminGet(admin, "/admin/reports/{id}", reportId));

        assertThat(detail.get("threadId").isNull()).isTrue();
        assertThat(detail.get("call").propertyNames()).containsExactlyInAnyOrder("id", "createdAt", "connectedAt",
                "endedAt");
        assertError(adminGet(admin, "/admin/reports/{id}/messages", reportId), 409, "REPORT_NOT_CHAT");
    }

    @Test
    void filtersAndCursor() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        String trainer = createTrainer();
        long first = report(member, trainer, thread(member, trainer, "CLOSED"));
        long second = report(member, trainer, thread(member, trainer, "CLOSED"));
        resolve(admin, first, "{\"action\":\"DISMISS\",\"reason\":\"a\"}").andExpect(status().isOk());
        String base = "/admin/reports?targetUserId=" + userId(trainer);

        adminGet(admin, base + "&status=OPEN").andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(second));
        adminGet(admin, base + "&status=RESOLVED").andExpect(jsonPath("$.items[0].id").value(first));
        adminGet(admin, base + "&targetRole=MEMBER").andExpect(jsonPath("$.items").isEmpty());
        adminGet(admin, base + "&targetRole=TRAINER").andExpect(jsonPath("$.items.length()").value(2));

        var page = body(adminGet(admin, base + "&size=1"));
        assertThat(page.at("/items/0/id").asLong()).isEqualTo(second);
        String cursor = page.get("nextCursor").asString();
        adminGet(admin, base + "&size=1&cursor=" + cursor).andExpect(jsonPath("$.items[0].id").value(first))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
        assertError(adminGet(admin, base + "&status=OPEN&cursor=" + cursor), 400, "INVALID_INPUT");
        assertError(adminGet(admin, "/admin/reports?status=NOPE"), 400, "INVALID_INPUT");
        assertError(adminGet(admin, "/admin/reports?targetRole=ADMIN"), 400, "INVALID_INPUT");
    }

    @Test
    void countsIncludeResolvedReports() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        String trainer = createTrainer();
        long first = report(member, trainer, thread(member, trainer, "CLOSED"));
        report(member, trainer, thread(member, trainer, "CLOSED"));
        report(trainer, member, thread(member, trainer, "CLOSED"));
        resolve(admin, first, "{\"action\":\"DISMISS\",\"reason\":\"a\"}").andExpect(status().isOk());

        adminGet(admin, "/admin/reports/{id}", first)
                .andExpect(jsonPath("$.target.reportedCount").value(2))
                .andExpect(jsonPath("$.target.reportingCount").value(1))
                .andExpect(jsonPath("$.reporter.reportedCount").value(1))
                .andExpect(jsonPath("$.reporter.reportingCount").value(2));
    }

    @Test
    void messagesAreNewestFirstWithSignedVideoAndNoAnalysis() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        String trainer = createTrainer();
        long threadId = thread(member, trainer, "ANSWERED");
        long video = video(member, "squat.mp4");
        long first = message(threadId, member, "자세를 봐 주세요", video);
        long second = message(threadId, trainer, "답변", null);
        jdbc.update("UPDATE feedback_messages SET target_video_id = ?, target_time_ms = 100 WHERE id = ?", video,
                second);
        long reportId = report(member, trainer, threadId);

        var page = body(adminGet(admin, "/admin/reports/{id}/messages?size=1", reportId));
        assertThat(page.at("/items/0/id").asLong()).isEqualTo(second);
        assertThat(page.at("/items/0/senderRole").asString()).isEqualTo("TRAINER");
        assertThat(page.at("/items/0/target/timeMs").asInt()).isEqualTo(100);
        var next = body(adminGet(admin, "/admin/reports/{id}/messages?cursor=" + page.get("nextCursor").asString(),
                reportId));
        assertThat(next.at("/items/0/id").asLong()).isEqualTo(first);
        assertThat(next.at("/items/0/video/url").asString()).contains("/media/videos/" + video, "sig=");
        assertThat(next.at("/items/0").propertyNames()).containsExactlyInAnyOrder("id", "senderRole", "text", "video",
                "target", "createdAt");

        long otherReport = report(member, trainer, thread(member, trainer, "CLOSED"));
        assertError(adminGet(admin, "/admin/reports/{id}/messages?cursor=" + page.get("nextCursor").asString(),
                otherReport), 400, "INVALID_INPUT");
        assertError(adminGet(admin, "/admin/reports/999999999/messages"), 404, "NOT_FOUND");
        assertError(adminGet(admin, "/admin/reports/999999999"), 404, "NOT_FOUND");
    }

    @Test
    void viewingIsLoggedAndContentIsWithheldWhenLoggingFails() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        String trainer = createTrainer();
        long threadId = thread(member, trainer, "CLOSED");
        message(threadId, member, "비밀 내용", null);
        long reportId = report(member, trainer, threadId);
        String logs = "SELECT count(*) FROM admin_audit_logs WHERE target_type = 'REPORT' AND target_id = ?";

        adminGet(admin, "/admin/reports").andExpect(status().isOk());
        assertThat(count(logs, reportId)).isZero();
        adminGet(admin, "/admin/reports/{id}", reportId).andExpect(status().isOk());
        adminGet(admin, "/admin/reports/{id}/messages", reportId).andExpect(status().isOk());
        assertThat(count(logs, reportId)).isEqualTo(2);

        jdbc.execute("""
                CREATE FUNCTION fail_audit() RETURNS trigger AS $$ BEGIN RAISE EXCEPTION 'no audit'; END $$
                LANGUAGE plpgsql
                """);
        jdbc.execute("CREATE TRIGGER fail_audit BEFORE INSERT ON admin_audit_logs EXECUTE FUNCTION fail_audit()");
        try {
            for (String path : new String[] {"/admin/reports/{id}", "/admin/reports/{id}/messages"}) {
                var response = adminGet(admin, path, reportId);
                assertError(response, 500, "INTERNAL_ERROR");
                assertThat(response.andReturn().getResponse().getContentAsString()).doesNotContain("비밀 내용", "욕설");
            }
            // 변경도 감사 로그와 함께 되돌아간다.
            assertError(adminPost(admin, "/admin/trainers/{id}/approval",
                    "{\"action\":\"REVOKE\",\"reason\":\"a\",\"expectedStatus\":\"APPROVED\"}",
                    userId(trainer)), 500, "INTERNAL_ERROR");
            assertThat(count("SELECT count(*) FROM trainer_profiles WHERE user_id = ? "
                    + "AND approval_status = 'APPROVED'", userId(trainer))).isEqualTo(1);
            assertError(resolve(admin, reportId, "{\"action\":\"WARN\",\"reason\":\"a\"}"), 500, "INTERNAL_ERROR");
        } finally {
            jdbc.execute("DROP TRIGGER fail_audit ON admin_audit_logs");
            jdbc.execute("DROP FUNCTION fail_audit()");
        }
        assertThat(count("SELECT count(*) FROM reports WHERE id = ? AND status = 'OPEN'", reportId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND warned_at IS NULL", userId(trainer)))
                .isEqualTo(1);
    }

    @Test
    void expiredSuspensionLooksActive() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long reportId = report(member, trainer, thread(member, trainer, "CLOSED"));
        suspend(trainer, Instant.now().minusSeconds(1));

        adminGet(createAdmin(), "/admin/reports/{id}", reportId)
                .andExpect(jsonPath("$.target.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.target.suspendedUntil").doesNotExist());
    }

    @Test
    void dismissWarnAndSuspend() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        String trainer = createTrainer();
        long dismissed = report(member, trainer, thread(member, trainer, "CLOSED"));
        long warned = report(member, trainer, thread(member, trainer, "CLOSED"));
        long suspended = report(member, trainer, thread(member, trainer, "CLOSED"));
        long untouched = report(member, trainer, thread(member, trainer, "CLOSED"));

        resolve(admin, dismissed, "{\"action\":\"DISMISS\",\"reason\":\" 근거 부족 \"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.action").value("DISMISS"))
                .andExpect(jsonPath("$.resolutionReason").value("근거 부족"))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
        adminGet(admin, "/admin/reports/{id}", dismissed)
                .andExpect(jsonPath("$.target.accountStatus").value("ACTIVE"));

        String token = accessToken(trainer);
        resolve(admin, warned, "{\"action\":\"WARN\",\"reason\":\"주의\"}").andExpect(status().isOk());
        perform(get(PREFIX + "/users/me").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.lastWarning.reason").value("주의"));

        resolve(admin, suspended, "{\"action\":\"SUSPEND\",\"reason\":\"욕설\",\"days\":7}").andExpect(status().isOk())
                .andExpect(jsonPath("$.target.accountStatus").value("SUSPENDED"));
        assertError(perform(get(PREFIX + "/users/me").header("Authorization", "Bearer " + token)), 401,
                "UNAUTHORIZED");
        adminGet(admin, "/admin/reports/{id}", untouched).andExpect(jsonPath("$.status").value("OPEN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"DISMISS\"}", "{\"action\":\"DISMISS\",\"reason\":\"  \"}",
            "{\"action\":\"NOPE\",\"reason\":\"a\"}", "{\"action\":\"SUSPEND\",\"reason\":\"a\"}",
            "{\"action\":\"SUSPEND\",\"reason\":\"a\",\"days\":8}",
            "{\"action\":\"SUSPEND\",\"reason\":\"a\",\"days\":\"7\"}",
            "{\"action\":\"DISMISS\",\"reason\":\"a\",\"days\":7}",
            "{\"action\":\"WARN\",\"reason\":\"a\",\"days\":null}"})
    void badResolveBodyIs400(String body) throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long reportId = report(member, trainer, thread(member, trainer, "CLOSED"));
        assertError(resolve(createAdmin(), reportId, body), 400, "INVALID_INPUT");
    }

    @Test
    void reasonLongerThan500Is400() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long reportId = report(member, trainer, thread(member, trainer, "CLOSED"));
        assertError(resolve(createAdmin(), reportId,
                "{\"action\":\"DISMISS\",\"reason\":\"" + "a".repeat(501) + "\"}"), 400, "INVALID_INPUT");
    }

    @Test
    void existingSuspensionIsKeptButExpiredOneIsReplaced() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        String trainer = createTrainer();
        long first = report(member, trainer, thread(member, trainer, "CLOSED"));
        long second = report(member, trainer, thread(member, trainer, "CLOSED"));
        suspend(trainer, null);

        resolve(admin, first, "{\"action\":\"SUSPEND\",\"reason\":\"새 사유\",\"days\":7}").andExpect(status().isOk())
                .andExpect(jsonPath("$.target.suspendedUntil").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT suspension_reason FROM users WHERE id = ?", String.class,
                userId(trainer))).isEqualTo("욕설을 확인했습니다.");

        suspend(trainer, Instant.now().minusSeconds(1));
        resolve(admin, second, "{\"action\":\"SUSPEND\",\"reason\":\"새 사유\",\"days\":7}").andExpect(status().isOk())
                .andExpect(jsonPath("$.target.suspendedUntil").isNotEmpty());
        assertThat(jdbc.queryForObject("SELECT suspension_reason FROM users WHERE id = ?", String.class,
                userId(trainer))).isEqualTo("새 사유");
    }

    @Test
    void aReportIsResolvedOnlyOnce() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        long reportId = report(member, trainer, thread(member, trainer, "CLOSED"));
        String first = createAdmin();
        String second = createAdmin();

        var statuses = together(
                () -> resolve(first, reportId, "{\"action\":\"DISMISS\",\"reason\":\"a\"}")
                        .andReturn().getResponse().getStatus(),
                () -> resolve(second, reportId, "{\"action\":\"WARN\",\"reason\":\"b\"}")
                        .andReturn().getResponse().getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertError(resolve(first, reportId, "{\"action\":\"DISMISS\",\"reason\":\"a\"}"), 409, "INVALID_STATE");
        assertThat(count("SELECT count(*) FROM admin_audit_logs WHERE target_type = 'REPORT' AND target_id = ?",
                reportId)).isEqualTo(1);
    }

    @Test
    void withdrawnTargetReportShowsTheCopyOnly() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        long chat = withdrawnReport(member, CHAT_EVIDENCE, Instant.now(), null, null);
        long callReport = withdrawnReport(member, CALL_EVIDENCE, Instant.now(), null, null);

        var detail = body(adminGet(admin, "/admin/reports/{id}", chat));
        assertThat(detail.at("/target/name").asString()).isEqualTo("탈퇴코치");
        assertThat(detail.at("/target/accountStatus").asString()).isEqualTo("WITHDRAWN");
        for (String field : new String[] {"id", "role", "photoUrl", "suspendedUntil", "reportedCount",
                "reportingCount"}) {
            assertThat(detail.at("/target/" + field).isNull()).as(field).isTrue();
        }
        assertThat(detail.get("threadId").isNull()).isTrue();
        assertThat(detail.get("call").isNull()).isTrue();
        adminGet(admin, "/admin/reports?targetRole=TRAINER&status=OPEN&size=50").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == %d)]".formatted(chat)).isNotEmpty());

        var messages = body(adminGet(admin, "/admin/reports/{id}/messages?size=1", chat));
        assertThat(messages.at("/items/0/id").asLong()).isEqualTo(6);
        var older = body(adminGet(admin, "/admin/reports/{id}/messages?cursor="
                + messages.get("nextCursor").asString(), chat));
        var video = older.at("/items/0/video");
        assertThat(video.get("fileName").asString()).isEqualTo("squat.mp4");
        for (String field : new String[] {"id", "durationMs", "url", "urlExpiresAt"}) {
            assertThat(video.get(field).isNull()).as(field).isTrue();
        }

        var call = body(adminGet(admin, "/admin/reports/{id}", callReport)).get("call");
        assertThat(call.get("id").isNull()).isTrue();
        assertThat(call.get("connectedAt").asString()).isEqualTo("2026-12-20T05:00:05Z");
        assertError(adminGet(admin, "/admin/reports/{id}/messages", callReport), 409, "REPORT_NOT_CHAT");
    }

    @Test
    void resolvingAWithdrawnReportDeletesItAfterResponding() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        long warned = withdrawnReport(member, CHAT_EVIDENCE, Instant.now(), null, null);
        long dismissed = withdrawnReport(member, CHAT_EVIDENCE, Instant.now(), null, null);

        assertError(resolve(admin, warned, "{\"action\":\"WARN\",\"reason\":\"a\"}"), 409, "INVALID_STATE");
        assertThat(count("SELECT count(*) FROM reports WHERE id = ? AND status = 'OPEN'", warned)).isEqualTo(1);
        resolve(admin, dismissed, "{\"action\":\"DISMISS\",\"reason\":\"a\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"));
        assertThat(count("SELECT count(*) FROM reports WHERE id = ?", dismissed)).isZero();
    }

    @ParameterizedTest
    @CsvSource({"7, 7", "30, 30", "null, 365"})
    void suspendingAWithdrawnTargetBansSignup(String days, int banned) throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        String kakaoId = "k" + UUID.randomUUID().toString().substring(0, 12);
        long reportId = withdrawnReport(createMember(), CALL_EVIDENCE, Instant.now(), bans.emailHash(email),
                bans.kakaoHash(kakaoId));

        resolve(createAdmin(), reportId, "{\"action\":\"SUSPEND\",\"reason\":\"a\",\"days\":" + days + "}")
                .andExpect(status().isOk());

        assertThat(bans.isBanned(email, null)).isTrue();
        assertThat(bans.isBanned(null, kakaoId)).isTrue();
        long remaining = jdbc.queryForObject("""
                SELECT round(extract(epoch FROM (expires_at - now())) / 86400) FROM signup_bans WHERE value_hash = ?
                """, Long.class, bans.emailHash(email));
        assertThat(remaining).isBetween((long) banned, banned + 1L);
    }

    @Test
    void dailyPurgeKeepsRowsInsideTheBoundary() {
        String admin = createAdmin();
        String member = createMember();
        long old = withdrawnReport(member, CALL_EVIDENCE, Instant.now().minus(Duration.ofDays(90).plusMinutes(1)),
                null, null);
        long recent = withdrawnReport(member, CALL_EVIDENCE, Instant.now().minus(Duration.ofDays(90).minusMinutes(1)),
                null, null);
        String mark = UUID.randomUUID().toString().substring(0, 20);
        String insert = """
                INSERT INTO admin_audit_logs (actor_id, action, result, reason, created_at)
                VALUES (?, 'TEST', 'SUCCESS', ?, now() - ?::interval)
                """;
        jdbc.update(insert, userId(admin), mark + "old", "90 days 1 minute");
        jdbc.update(insert, userId(admin), mark + "new", "89 days 23 hours 59 minutes");
        bans.add(SignupBans.Kind.EMAIL, mark + "old", Instant.now().minusSeconds(1));
        bans.add(SignupBans.Kind.EMAIL, mark + "new", Instant.now().plusSeconds(60));

        sweeper.purgeExpired();

        assertThat(count("SELECT count(*) FROM reports WHERE id = ?", old)).isZero();
        assertThat(count("SELECT count(*) FROM reports WHERE id = ?", recent)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT reason FROM admin_audit_logs WHERE reason LIKE ?", String.class,
                mark + "%")).containsExactly(mark + "new");
        assertThat(jdbc.queryForList("SELECT value_hash FROM signup_bans WHERE value_hash LIKE ?", String.class,
                mark + "%")).containsExactly(mark + "new");
        jdbc.update("DELETE FROM signup_bans WHERE value_hash LIKE ?", mark + "%");
    }
}
