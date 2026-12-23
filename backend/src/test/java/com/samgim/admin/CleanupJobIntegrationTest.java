package com.samgim.admin;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CleanupJobIntegrationTest extends AdminTestSupport {
    @BeforeEach
    void clearJobs() {
        jdbc.update("DELETE FROM cleanup_jobs");
    }

    private long job(String kind, String target, Duration age) {
        var createdAt = Instant.now().minus(age).atOffset(ZoneOffset.UTC);
        return jdbc.queryForObject("""
                INSERT INTO cleanup_jobs (kind, target, next_attempt_at, created_at) VALUES (?, ?, ?, ?) RETURNING id
                """, Long.class, kind, target, createdAt.plusYears(10), createdAt);
    }

    private ResultActions complete(String admin, long jobId, String body) throws Exception {
        return adminPost(admin, "/admin/cleanup-jobs/{id}/complete", body, jobId);
    }

    @Test
    void listIsOldestFirstWithDueDates() throws Exception {
        String admin = createAdmin();
        long recent = job("FORM_DELETE", "RECENTCODE", Duration.ofDays(1));
        long overdue = job("FORM_DELETE", "OLDCODE123", Duration.ofDays(8));
        job("MEDIA_DELETE", "videos/a.mp4", Duration.ofDays(30));

        var page = body(adminGet(admin, "/admin/cleanup-jobs?size=1"));
        assertThat(page.at("/items/0/id").asLong()).isEqualTo(overdue);
        assertThat(page.at("/items/0/overdue").asBoolean()).isTrue();
        assertThat(page.at("/items/0/applicationCode").asString()).isEqualTo("OLDCODE123");
        assertThat(Duration.between(Instant.parse(page.at("/items/0/createdAt").asString()),
                Instant.parse(page.at("/items/0/dueAt").asString()))).isEqualTo(Duration.ofDays(7));
        adminGet(admin, "/admin/cleanup-jobs?kind=FORM_DELETE&cursor=" + page.get("nextCursor").asString())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(recent))
                .andExpect(jsonPath("$.items[0].overdue").value(false));
        assertError(adminGet(admin, "/admin/cleanup-jobs?kind=MEDIA_DELETE"), 400, "INVALID_INPUT");
    }

    @Test
    void completingDeletesTheJobAndLogsOnlyTheResult() throws Exception {
        String admin = createAdmin();
        long id = job("FORM_DELETE", "SECRETCODE", Duration.ofDays(1));

        complete(admin, id, "{\"result\":\"NOT_FOUND\"}").andExpect(status().isNoContent());
        complete(admin, id, "{\"result\":\"DELETED\"}").andExpect(status().isNoContent());

        assertThat(count("SELECT count(*) FROM cleanup_jobs WHERE id = ?", id)).isZero();
        assertThat(count("""
                SELECT count(*) FROM admin_audit_logs WHERE actor_id = ? AND action = 'FORM_DELETE_COMPLETED'
                  AND result = 'NOT_FOUND' AND target_type IS NULL AND target_id IS NULL AND reason IS NULL
                  AND before_state IS NULL AND after_state IS NULL
                """, userId(admin))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM admin_audit_logs WHERE actor_id = ?", userId(admin))).isEqualTo(1);
    }

    @Test
    void otherKindsCannotBeCompleted() throws Exception {
        long id = job("KAKAO_UNLINK", "123", Duration.ofDays(1));
        assertError(complete(createAdmin(), id, "{\"result\":\"DELETED\"}"), 409, "INVALID_JOB_KIND");
        assertThat(count("SELECT count(*) FROM cleanup_jobs WHERE id = ?", id)).isEqualTo(1);
        jdbc.update("DELETE FROM cleanup_jobs");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"result\":null}", "{\"result\":\"DONE\"}"})
    void unknownResultIs400(String body) throws Exception {
        assertError(complete(createAdmin(), 1, body), 400, "INVALID_INPUT");
    }
}
