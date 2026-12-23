package com.samgim.auth;

import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RoleIntegrationTest extends ApiTestSupport {
    // 아직 컨트롤러가 없는 주소라 권한을 통과하면 404다.
    private static final String ADMIN_PATH = PREFIX + "/admin/no-such-page";

    @Test
    void adminPathsAreForAdminsOnly() throws Exception {
        assertError(as(createAdmin(), get(ADMIN_PATH)), 404, "NOT_FOUND");
        assertError(as(createMember(), get(ADMIN_PATH)), 403, "FORBIDDEN");
        assertError(as(createTrainer(), get(ADMIN_PATH)), 403, "FORBIDDEN");
        assertError(perform(get(ADMIN_PATH)), 401, "UNAUTHORIZED");
    }

    @Test
    void adminLoginIsPublic() throws Exception {
        var request = json(post(PREFIX + "/admin/auth/login"), "{}").header("Authorization", "Bearer garbage");
        assertThat(perform(request).andReturn().getResponse().getStatus()).isNotIn(401, 403);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/analyses", "/analyses/1", "/feedback-threads", "/feedback-threads/1", "/call-requests",
            "/call-requests/1", "/calls", "/calls/1", "/trainers", "/trainers/1", "/trainers/me",
            "/trainers/me/requests"})
    void adminsCannotReadMemberAndTrainerApis(String path) throws Exception {
        assertError(as(createAdmin(), get(PREFIX + path)), 403, "FORBIDDEN");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/analyses", "/videos", "/feedback-threads", "/feedback-threads/1/messages", "/call-requests",
            "/call-assignments/1/accept", "/calls/1/end"})
    void adminsCannotWriteToMemberAndTrainerApis(String path) throws Exception {
        assertError(as(createAdmin(), json(post(PREFIX + path), "{}")), 403, "FORBIDDEN");
    }

    @Test
    void adminsCanReadTheirOwnAccountOnly() throws Exception {
        String admin = createAdmin();
        as(admin, get(PREFIX + "/users/me")).andExpect(status().isOk());
        assertError(as(admin, json(put(PREFIX + "/trainers/me/availability"), "{\"available\":true}")),
                403, "FORBIDDEN");
    }

    @Test
    void memberAndTrainerPermissionsAreUnchanged() throws Exception {
        String member = createMember();
        String trainer = createTrainer();
        as(member, get(PREFIX + "/analyses")).andExpect(status().isOk());
        as(member, get(PREFIX + "/trainers")).andExpect(status().isOk());
        as(trainer, get(PREFIX + "/trainers/me")).andExpect(status().isOk());
        as(trainer, get(PREFIX + "/calls")).andExpect(status().isOk());
        assertError(as(trainer, get(PREFIX + "/analyses")), 403, "FORBIDDEN");
        assertError(as(member, get(PREFIX + "/trainers/me")), 403, "FORBIDDEN");
    }
}
