package com.samgim.auth;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.samgim.common.ApiException;
import com.samgim.common.Texts;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 카카오 서버 호출. DB 트랜잭션 밖에서 부른다. 코드, 토큰, 응답 본문은 로그에 남기지 않는다. */
@Component
@EnableConfigurationProperties(KakaoProperties.class)
class KakaoClient {
    private static final Logger log = LoggerFactory.getLogger(KakaoClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final int NOT_LINKED = -101;

    private final KakaoProperties properties;
    private final ObjectMapper mapper;
    private final RestClient rest;
    private final ExecutorService calls = Executors.newVirtualThreadPerTaskExecutor();

    KakaoClient(KakaoProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT)
                .build());
        factory.setReadTimeout(TIMEOUT);
        this.rest = RestClient.builder().requestFactory(factory).build();
    }

    /** 로그인 설정이 있고 허용한 redirectUri인지. 설정이 없으면 503이다. */
    boolean allows(String redirectUri) {
        if (isBlank(properties.restApiKey())) {
            throw unavailable();
        }
        return properties.redirectUris().contains(redirectUri);
    }

    /** 인가 코드를 토큰으로 바꾸고 사용자를 조회한다. 두 호출을 합쳐 5초를 넘기지 않는다. */
    Profile fetchProfile(String code, String redirectUri) {
        return within(() -> {
            var form = new LinkedMultiValueMap<String, String>();
            form.add("grant_type", "authorization_code");
            form.add("client_id", properties.restApiKey());
            form.add("redirect_uri", redirectUri);
            form.add("code", code);
            if (!isBlank(properties.clientSecret())) {
                form.add("client_secret", properties.clientSecret());
            }
            JsonNode token;
            try {
                token = post(properties.authUrl() + "/oauth/token", null, form);
            } catch (HttpClientErrorException.BadRequest exception) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "KAKAO_LOGIN_FAILED",
                        "카카오 로그인을 다시 해 주세요.");
            }
            JsonNode user = rest.get()
                    .uri(properties.apiUrl() + "/v2/user/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.required("access_token").asString())
                    .retrieve()
                    .body(JsonNode.class);
            return profile(user);
        });
    }

    /** 이미 끊긴 연결도 성공으로 본다. */
    void unlink(String kakaoId) {
        if (isBlank(properties.adminKey())) {
            throw unavailable();
        }
        within(() -> {
            var form = new LinkedMultiValueMap<String, String>();
            form.add("target_id_type", "user_id");
            form.add("target_id", kakaoId);
            try {
                post(properties.apiUrl() + "/v1/user/unlink", "KakaoAK " + properties.adminKey(), form);
            } catch (HttpClientErrorException.BadRequest exception) {
                if (mapper.readTree(exception.getResponseBodyAsByteArray()).path("code").asInt() != NOT_LINKED) {
                    throw exception;
                }
            }
            return null;
        });
    }

    private JsonNode post(String url, String authorization, MultiValueMap<String, String> form) {
        var request = rest.post().uri(url).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        if (authorization != null) {
            request.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        return request.body(form).retrieve().body(JsonNode.class);
    }

    private static Profile profile(JsonNode user) {
        JsonNode account = user.path("kakao_account");
        // 유효하고 인증된 이메일만 쓴다.
        String email = account.path("is_email_valid").asBoolean(false)
                && account.path("is_email_verified").asBoolean(false)
                ? account.path("email").asString("").trim().toLowerCase(java.util.Locale.ROOT) : "";
        if (email.isEmpty() || email.length() > 255 || Texts.hasNul(email)) {
            email = null;
        }
        String name = account.path("profile").path("nickname").asString("").replace("\0", "").strip();
        if (Texts.length(name) > 50) {
            name = name.substring(0, name.offsetByCodePoints(0, 50)).strip();
        }
        return new Profile(Long.toString(user.required("id").asLong()), email, name.isEmpty() ? null : name);
    }

    private <T> T within(Callable<T> call) {
        var result = calls.submit(call);
        try {
            return result.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            result.cancel(true);
            log.warn("카카오가 5초 안에 응답하지 않았습니다.");
            throw unavailable();
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof ApiException apiException) {
                throw apiException;
            }
            log.warn("카카오 호출에 실패했습니다: {}", exception.getCause().getClass().getSimpleName());
            throw unavailable();
        } catch (InterruptedException exception) {
            result.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "KAKAO_UNAVAILABLE",
                "지금은 카카오를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @PreDestroy
    void shutdown() {
        calls.shutdownNow();
    }

    record Profile(String kakaoId, String email, String name) {}
}
