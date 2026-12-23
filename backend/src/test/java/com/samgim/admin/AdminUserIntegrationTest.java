package com.samgim.admin;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminUserIntegrationTest extends AdminTestSupport {
    @Autowired private AdminSweeper sweeper;
    @Autowired private Environment environment;

    private String rename(String email, String name) {
        jdbc.update("UPDATE users SET name = ? WHERE email = ?", name, email);
        return email;
    }

    private JsonNode search(String admin, String q, String extra) throws Exception {
        return body(as(admin, get(PREFIX + "/admin/users" + extra).param("q", q))).get("items");
    }

    private ResultActions suspendBy(String admin, long userId, String body) throws Exception {
        return adminPost(admin, "/admin/users/{id}/suspend", body, userId);
    }

    private ResultActions unsuspendBy(String admin, long userId) throws Exception {
        return adminPost(admin, "/admin/users/{id}/unsuspend", "{\"reason\":\"재검토\"}", userId);
    }

    @Test
    void searchCombinesFiltersAndTreatsWildcardsLiterally() throws Exception {
        String admin = createAdmin();
        String mark = UUID.randomUUID().toString().substring(0, 8);
        String literal = rename(createMember(), mark + "a%_\\b");
        rename(createMember(), mark + "axyzb");
        String trainer = rename(createTrainer(), mark + "Coach");
        rename(createAdmin(), mark + "admin");

        assertThat(search(admin, mark, "").size()).isEqualTo(3);
        assertThat(search(admin, mark + "A%_\\", "").size()).isEqualTo(1);
        assertThat(search(admin, "  " + mark.toUpperCase() + "coach ", "").size()).isEqualTo(1);
        assertThat(search(admin, mark, "?role=TRAINER").size()).isEqualTo(1);
        assertThat(search(admin, mark, "?role=TRAINER&accountStatus=SUSPENDED").size()).isZero();
        assertThat(search(admin, mark, "?email=" + literal).size()).isEqualTo(1);
        assertThat(search(admin, literal.substring(3, 30), "").size()).isEqualTo(1);
        assertThat(search(admin, mark, "?role=MEMBER").get(0).get("photoUrl").isNull()).isTrue();

        jdbc.update("UPDATE trainer_profiles SET photo_key = ? WHERE user_id = ?", mark + ".jpg", userId(trainer));
        assertThat(search(admin, mark, "?role=TRAINER").get(0).get("photoUrl").asString()).endsWith(mark + ".jpg");

        var first = body(as(admin, get(PREFIX + "/admin/users?size=2").param("q", mark)));
        String cursor = first.get("nextCursor").asString();
        var rest = body(as(admin, get(PREFIX + "/admin/users?size=2&cursor=" + cursor).param("q", mark)));
        assertThat(rest.get("items").size()).isEqualTo(1);
        assertThat(rest.get("nextCursor").isNull()).isTrue();
        assertError(as(admin, get(PREFIX + "/admin/users?cursor=" + cursor).param("q", "other")), 400,
                "INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"   ", ""})
    void blankSearchIs400(String q) throws Exception {
        String admin = createAdmin();
        assertError(as(admin, get(PREFIX + "/admin/users").param("q", q)), 400, "INVALID_INPUT");
        assertError(as(admin, get(PREFIX + "/admin/users").param("q", "a".repeat(101))), 400, "INVALID_INPUT");
        assertError(as(admin, get(PREFIX + "/admin/users?role=ADMIN")), 400, "INVALID_INPUT");
        assertError(as(admin, get(PREFIX + "/admin/users?accountStatus=GONE")), 400, "INVALID_INPUT");
    }

    @Test
    void expiredSuspensionCountsAsActive() throws Exception {
        String admin = createAdmin();
        String member = createMember();
        suspend(member, Instant.now().minusSeconds(1));

        adminGet(admin, "/admin/users?accountStatus=ACTIVE&email=" + member)
                .andExpect(jsonPath("$.items[0].accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].suspendedUntil").doesNotExist())
                .andExpect(jsonPath("$.items[0].suspensionReason").doesNotExist());
        adminGet(admin, "/admin/users?accountStatus=SUSPENDED&email=" + member)
                .andExpect(jsonPath("$.items").isEmpty());
        assertError(unsuspendBy(admin, userId(member)), 409, "INVALID_STATE");
    }

    @Test
    void suspendSetsPeriodAndDeletesSessions() throws Exception {
        String admin = createAdmin();
        for (String days : new String[] {"7", "30", "null"}) {
            String member = createMember();
            String token = accessToken(member);

            var response = suspendBy(admin, userId(member),
                    "{\"reason\":\" 거짓 신고 \",\"days\":" + days + "}");
            response.andExpect(status().isOk());
            var user = body(response);

            assertThat(user).isEqualTo(body(adminGet(admin, "/admin/users?email=" + member)).at("/items/0"));
            assertThat(user.get("suspensionReason").asString()).isEqualTo("거짓 신고");
            if (days.equals("null")) {
                assertThat(user.get("suspendedUntil").isNull()).isTrue();
            } else {
                assertThat(Duration.between(Instant.parse(user.get("suspendedAt").asString()),
                        Instant.parse(user.get("suspendedUntil").asString())))
                        .isEqualTo(Duration.ofDays(Integer.parseInt(days)));
            }
            assertError(perform(get(PREFIX + "/users/me").header("Authorization", "Bearer " + token)), 401,
                    "UNAUTHORIZED");
            assertError(suspendBy(admin, userId(member), "{\"reason\":\"또\",\"days\":7}"), 409, "INVALID_STATE");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"days\":7}", "{\"reason\":\"a\"}", "{\"reason\":\"a\",\"days\":8}",
            "{\"reason\":\"a\",\"days\":\"7\"}", "{\"reason\":\"a\",\"days\":7.0}", "{\"reason\":\" \",\"days\":7}",
            "[]"})
    void badSuspendBodyIs400(String body) throws Exception {
        String member = createMember();
        assertError(suspendBy(createAdmin(), userId(member), body), 400, "INVALID_INPUT");
    }

    @Test
    void adminsAndUnknownAccountsAre404() throws Exception {
        String admin = createAdmin();
        for (long id : new long[] {userId(createAdmin()), 999_999_999L}) {
            assertError(suspendBy(admin, id, "{\"reason\":\"a\",\"days\":7}"), 404, "NOT_FOUND");
            assertError(unsuspendBy(admin, id), 404, "NOT_FOUND");
        }
    }

    @Test
    void unsuspendClearsEverythingButRestoresNothing() throws Exception {
        String admin = createAdmin();
        String trainer = createTrainer();
        jdbc.update("UPDATE trainer_profiles SET is_available = true WHERE user_id = ?", userId(trainer));
        suspendBy(admin, userId(trainer), "{\"reason\":\"사유\",\"days\":7}").andExpect(status().isOk());

        unsuspendBy(admin, userId(trainer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId(trainer)))
                .andExpect(jsonPath("$.accountStatus").value("ACTIVE"));

        assertThat(count("""
                SELECT count(*) FROM users WHERE id = ? AND suspended_at IS NULL AND suspended_until IS NULL
                  AND suspension_reason IS NULL
                """, userId(trainer))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM auth_sessions WHERE user_id = ?", userId(trainer))).isZero();
        assertThat(count("SELECT count(*) FROM trainer_profiles WHERE user_id = ? AND is_available", userId(trainer)))
                .isZero();
        perform(json(post(PREFIX + "/auth/login"), """
                {"email":"%s","password":"%s","role":"TRAINER"}
                """.formatted(trainer, PASSWORD))).andExpect(status().isOk());
        assertError(unsuspendBy(admin, userId(trainer)), 409, "INVALID_STATE");
    }

    @Test
    void sweeperReleasesOnlyExpiredSuspensionsWithoutAuditLog() {
        String expired = createMember();
        String running = createMember();
        String endless = createMember();
        suspend(expired, Instant.now().minusSeconds(1));
        suspend(running, Instant.now().plusSeconds(3600));
        suspend(endless, null);
        int logs = count("SELECT count(*) FROM admin_audit_logs");

        sweeper.releaseExpiredSuspensions();

        String sql = "SELECT account_status FROM users WHERE email = ?";
        assertThat(jdbc.queryForObject(sql, String.class, expired)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject(sql, String.class, running)).isEqualTo("SUSPENDED");
        assertThat(jdbc.queryForObject(sql, String.class, endless)).isEqualTo("SUSPENDED");
        assertThat(count("SELECT count(*) FROM admin_audit_logs")).isEqualTo(logs);
    }

    @Test
    void sweeperRunsEveryMinuteAndPurgeEveryDay() throws Exception {
        assertThat(AdminSweeper.class.getDeclaredMethod("releaseExpiredSuspensions")
                .getAnnotation(Scheduled.class).fixedDelayString()).isEqualTo("${app.admin.release-interval:1m}");
        assertThat(AdminSweeper.class.getDeclaredMethod("purgeExpired")
                .getAnnotation(Scheduled.class).fixedDelayString()).isEqualTo("${app.admin.purge-interval:24h}");
        assertThat(environment.getProperty("app.admin.release-interval")).isNull();
        assertThat(environment.getProperty("app.admin.purge-interval")).isNull();
    }

    @Test
    void summaryCountsReportsAndEffectiveSuspensions() throws Exception {
        String admin = createAdmin();
        var before = body(adminGet(admin, "/admin/summary"));
        String member = createMember();
        String trainer = createTrainer();
        report(member, trainer, thread(member, trainer, "CLOSED"));
        long resolved = report(trainer, member, thread(member, trainer, "CLOSED"));
        adminPost(admin, "/admin/reports/{id}/resolve", "{\"action\":\"DISMISS\",\"reason\":\"a\"}", resolved)
                .andExpect(status().isOk());
        suspend(member, null);
        suspend(trainer, Instant.now().minusSeconds(1));

        var after = body(adminGet(admin, "/admin/summary"));

        assertThat(after.get("openReports").asLong() - before.get("openReports").asLong()).isEqualTo(1);
        assertThat(after.get("totalReports").asLong() - before.get("totalReports").asLong()).isEqualTo(2);
        assertThat(after.get("suspendedUsers").asLong() - before.get("suspendedUsers").asLong()).isEqualTo(1);
    }
}
