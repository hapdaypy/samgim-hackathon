package com.samgim.auth;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 계정 테스트는 가짜 카카오와 메일 대역을 쓰는 컨텍스트 하나를 함께 쓴다. */
@TestPropertySource(properties = {
        "spring.mail.host=mail.invalid",
        "app.kakao.rest-api-key=test-rest-key",
        "app.kakao.client-secret=test-client-secret",
        "app.kakao.admin-key=test-admin-key",
        "app.kakao.redirect-uris=http://localhost:3000/auth/kakao, https://app.example.com/auth/kakao"
})
abstract class AccountTestSupport extends RealtimeTestSupport {
    static final FakeKakao KAKAO = new FakeKakao();
    static final String REDIRECT = "http://localhost:3000/auth/kakao";
    static final String NEW_PASSWORD = "new-password-1";

    @DynamicPropertySource
    static void kakao(DynamicPropertyRegistry registry) {
        registry.add("app.kakao.auth-url", KAKAO::url);
        registry.add("app.kakao.api-url", KAKAO::url);
    }

    @MockitoBean JavaMailSender mail;

    final Map<String, List<String>> mailbox = new ConcurrentHashMap<>();

    @BeforeEach
    void captureMail() {
        doAnswer(invocation -> {
            SimpleMailMessage message = invocation.getArgument(0);
            mailbox.computeIfAbsent(message.getTo()[0], ignored -> new CopyOnWriteArrayList<>())
                    .add(message.getText().replaceAll("(?s)^인증번호: (\\d{6}).*", "$1"));
            return null;
        }).when(mail).send(any(SimpleMailMessage.class));
    }

    static String newEmail() {
        return "new-" + UUID.randomUUID() + "@example.com";
    }

    static String newIp() {
        var random = ThreadLocalRandom.current();
        return "10." + random.nextInt(256) + "." + random.nextInt(256) + "." + random.nextInt(256);
    }

    ResultActions call(String path, Map<String, ?> body, String ip) throws Exception {
        MockHttpServletRequestBuilder request = json(post(PREFIX + path), mapper.writeValueAsString(body));
        return perform(request.with(servlet -> {
            servlet.setRemoteAddr(ip);
            return servlet;
        }));
    }

    ResultActions call(String path, Map<String, ?> body) throws Exception {
        return call(path, body, newIp());
    }

    /** null 값을 넣을 수 있는 본문. */
    static Map<String, Object> fields(Object... pairs) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    static Map<String, Object> agreements() {
        return fields("termsVersion", "1.0", "privacyVersion", "1.0", "over14", true);
    }

    ResultActions requestCode(String email, String purpose) throws Exception {
        return call("/auth/email-codes", fields("email", email, "purpose", purpose));
    }

    ResultActions verifyCode(String email, String purpose, String code) throws Exception {
        return call("/auth/email-codes/verify", fields("email", email, "purpose", purpose, "code", code));
    }

    /** 60초 제한에 걸리지 않게 지난 요청을 앞당긴다. */
    void ageCodes(String email) {
        jdbc.update("UPDATE email_verifications SET created_at = created_at - interval '61 seconds' WHERE email = ?",
                email);
    }

    /** 번호를 새로 받아 돌려준다. */
    String code(String email, String purpose) throws Exception {
        ageCodes(email);
        int before = mailbox.getOrDefault(email, List.of()).size();
        requestCode(email, purpose).andExpect(status().isNoContent());
        await().atMost(Duration.ofSeconds(5)).until(() -> mailbox.getOrDefault(email, List.of()).size() > before);
        return mailbox.get(email).getLast();
    }

    String verification(String email, String purpose) throws Exception {
        String code = code(email, purpose);
        return body(verifyCode(email, purpose, code).andExpect(status().isOk())).get("verificationToken").asString();
    }

    ResultActions signup(String role, String token, String password, String name) throws Exception {
        return call("/auth/signup", fields("role", role, "verificationToken", token, "password", password,
                "name", name, "agreements", agreements()));
    }

    ResultActions login(String email, String password, String role, String ip) throws Exception {
        return call("/auth/login", fields("email", email, "password", password, "role", role), ip);
    }

    ResultActions kakaoLogin(String code, String role) throws Exception {
        return call("/auth/kakao", fields("code", code, "redirectUri", REDIRECT, "role", role));
    }

    JsonNode kakaoTicket(String code, String role) throws Exception {
        return body(kakaoLogin(code, role).andExpect(status().isOk()));
    }

    String ticket(String code) throws Exception {
        return kakaoTicket(code, "MEMBER").get("kakaoTicket").asString();
    }

    ResultActions kakaoSignup(String role, String ticket, String verificationToken, String name) throws Exception {
        return call("/auth/kakao/signup", fields("role", role, "kakaoTicket", ticket,
                "verificationToken", verificationToken, "name", name, "agreements", agreements()));
    }

    ResultActions link(String role, String ticket, String password, String verificationToken) throws Exception {
        return call("/auth/kakao/link", fields("role", role, "kakaoTicket", ticket, "password", password,
                "verificationToken", verificationToken));
    }

    int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    int sessionCount(String email) {
        return count("SELECT count(*) FROM auth_sessions s JOIN users u ON u.id = s.user_id WHERE u.email = ?", email);
    }

    /** 두 요청을 동시에 보내고 상태 코드를 작은 것부터 돌려준다. */
    static List<Integer> race(int threads, Supplier<ResultActions> request) throws Exception {
        var barrier = new CyclicBarrier(threads);
        var futures = new ArrayList<CompletableFuture<Integer>>();
        for (int i = 0; i < threads; i++) {
            var future = new CompletableFuture<Integer>();
            new Thread(() -> {
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                    future.complete(request.get().andReturn().getResponse().getStatus());
                } catch (Exception exception) {
                    future.completeExceptionally(exception);
                }
            }).start();
            futures.add(future);
        }
        var statuses = new ArrayList<Integer>();
        for (var future : futures) {
            statuses.add(future.get(30, TimeUnit.SECONDS));
        }
        statuses.sort(null);
        return statuses;
    }

    static Supplier<ResultActions> unchecked(Request request) {
        return () -> {
            try {
                return request.send();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        };
    }

    interface Request {
        ResultActions send() throws Exception;
    }
}
