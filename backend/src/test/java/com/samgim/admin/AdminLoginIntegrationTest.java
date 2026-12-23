package com.samgim.admin;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminLoginIntegrationTest extends AdminTestSupport {
    // 다른 테스트의 실패가 IP 제한에 섞이지 않게 테스트마다 다른 주소를 쓴다.
    private final String ip = "10." + ThreadLocalRandom.current().nextInt(256) + "."
            + ThreadLocalRandom.current().nextInt(256) + ".1";

    private ResultActions login(String email, String password) throws Exception {
        return perform(json(post(PREFIX + "/admin/auth/login"), """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password)).with(request -> {
            request.setRemoteAddr(ip);
            return request;
        }));
    }

    /** 일반 로그인에 관리자 계정을 넣은 실패와 관리자 로그인의 실패를 합쳐 10번이면 두 곳 모두 막힌다. */
    @Test
    void failuresAreCountedTogetherWithTheGeneralLogin() throws Exception {
        String admin = createAdmin();
        for (int failure = 0; failure < 5; failure++) {
            assertError(login(admin, "wrong-password"), 401, "INVALID_CREDENTIALS");
            assertError(generalLogin(admin, "wrong-password"), 401, "INVALID_CREDENTIALS");
        }
        assertError(login(admin, PASSWORD), 429, "TOO_MANY_REQUESTS");
        assertError(generalLogin(admin, PASSWORD), 429, "TOO_MANY_REQUESTS");
    }

    private ResultActions generalLogin(String email, String password) throws Exception {
        return perform(json(post(PREFIX + "/auth/login"), """
                {"email": "%s", "password": "%s", "role": "MEMBER"}
                """.formatted(email, password)).with(request -> {
            request.setRemoteAddr(ip);
            return request;
        }));
    }

    @Test
    void adminLoginGivesShortTokenAndEightHourSession() throws Exception {
        String admin = createAdmin();
        var response = login("  " + admin.toUpperCase() + " ", PASSWORD);
        response.andExpect(status().isOk());
        var json = body(response);
        assertThat(json.at("/user/role").asString()).isEqualTo("ADMIN");
        assertThat(Duration.between(Instant.now(), Instant.parse(json.get("expiresAt").asString())))
                .isBetween(Duration.ofMinutes(14), Duration.ofMinutes(15));
        assertThat(Duration.between(Instant.now(), Instant.parse(json.get("refreshExpiresAt").asString())))
                .isBetween(Duration.ofMinutes(479), Duration.ofHours(8));
    }

    @Test
    void everyFailureLooksTheSame() throws Exception {
        assertError(login("nobody@example.com", PASSWORD), 401, "INVALID_CREDENTIALS");
        assertError(login(createAdmin(), "wrong-password"), 401, "INVALID_CREDENTIALS");
        assertError(login(createMember(), PASSWORD), 401, "INVALID_CREDENTIALS");
        assertError(login(createTrainer(), PASSWORD), 401, "INVALID_CREDENTIALS");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"email\": \"a@example.com\"}", "{\"email\": 1, \"password\": \"x\"}"})
    void badInputIs400(String body) throws Exception {
        assertError(perform(json(post(PREFIX + "/admin/auth/login"), body)), 400, "INVALID_INPUT");
    }
}
