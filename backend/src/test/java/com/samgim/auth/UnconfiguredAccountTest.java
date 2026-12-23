package com.samgim.auth;

import java.net.ServerSocket;
import java.util.List;
import java.util.UUID;

import com.samgim.common.ApiException;
import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 카카오와 메일 설정이 없는 기본 컨텍스트. */
class UnconfiguredAccountTest extends ApiTestSupport {
    @Test
    void startsWithoutKakaoAndMailSettings() throws Exception {
        assertError(perform(json(post(PREFIX + "/auth/kakao"),
                "{\"code\":\"c\",\"redirectUri\":\"http://localhost:3000\",\"role\":\"MEMBER\"}")),
                503, "KAKAO_UNAVAILABLE");
        perform(json(post(PREFIX + "/auth/email-codes"),
                "{\"email\":\"" + UUID.randomUUID() + "@example.com\",\"purpose\":\"SIGNUP\"}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void shortSecretsStopStartup() {
        String shortSecret = "a".repeat(31);
        assertThatThrownBy(() -> new EmailVerifications(null, null, null, transactionManager, shortSecret))
                .hasMessageContaining("AUTH_CODE_SECRET");
        assertThatThrownBy(() -> new SignupBans(null, shortSecret)).hasMessageContaining("BAN_HASH_SECRET");
    }

    @Test
    void unreachableKakaoIsUnavailable() throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        String closed = "http://127.0.0.1:" + port;
        var client = new KakaoClient(new KakaoProperties("key", null, "admin", List.of(), closed, closed),
                new ObjectMapper());
        assertThatThrownBy(() -> client.fetchProfile("code", "uri"))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo("KAKAO_UNAVAILABLE"));
        client.shutdown();
    }
}
