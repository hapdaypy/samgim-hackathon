package com.samgim;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.Exercise;
import com.samgim.common.JwtTokenProvider;
import com.samgim.common.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(StageZeroIntegrationTest.TestController.class)
class StageZeroIntegrationTest {
    private static final String PREFIX = "/api/v1";
    private static final String TEST_PATH = PREFIX + "/test";
    private static final String ALLOWED_ORIGIN = "http://localhost:3000";
    private static final String APP_ORIGIN = "https://localhost";
    private static final String JWT_SECRET = UUID.randomUUID().toString();

    // 캐시된 컨텍스트의 스케줄러가 계속 쓰므로 클래스가 끝나도 멈추지 않는다. 종료할 때 Testcontainers가 정리한다.
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_USERNAME", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
        registry.add("JWT_SECRET", () -> JWT_SECRET);
        registry.add("CORS_ALLOWED_ORIGIN", () -> ALLOWED_ORIGIN + ", " + APP_ORIGIN);
    }

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider tokens;
    @Autowired JwtEncoder encoder;
    @Autowired JwtDecoder decoder;
    @Autowired Flyway flyway;
    @Autowired JdbcTemplate jdbc;

    @Test
    void contextLoadsWithPostgresAndFlyway() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class))
                .isEqualTo(POSTGRES.getDatabaseName());
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
    }

    @Test
    void protectedRouteRequiresToken() throws Exception {
        assertError(get(TEST_PATH + "/trainer"), 401, "UNAUTHORIZED");
    }

    @Test
    void loginPathIsPublic() throws Exception {
        assertError(post(PREFIX + "/auth/login"), 400, "INVALID_INPUT");
    }

    @Test
    void invalidTokenIsUnauthorized() throws Exception {
        assertError(get(TEST_PATH + "/trainer").header(HttpHeaders.AUTHORIZATION, "Bearer bad"),
                401, "UNAUTHORIZED");
    }

    @Test
    void expiredTokenIsUnauthorized() throws Exception {
        Instant expiresAt = Instant.now().minusSeconds(1);
        var claims = JwtClaimsSet.builder()
                .subject("42")
                .claim("role", Role.TRAINER.name())
                .issuedAt(expiresAt.minus(Duration.ofHours(24)))
                .expiresAt(expiresAt)
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        assertError(get(TEST_PATH + "/trainer").header(HttpHeaders.AUTHORIZATION, "Bearer " + token),
                401, "UNAUTHORIZED");
    }

    @Test
    void wrongRoleIsForbidden() throws Exception {
        assertError(get(TEST_PATH + "/trainer")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(Role.MEMBER).accessToken()),
                403, "FORBIDDEN");
    }

    @Test
    void validTokenSuppliesSubjectAndExpiresAfter1Hour() throws Exception {
        var token = token(Role.TRAINER);
        Jwt decoded = decoder.decode(token.accessToken());
        assertThat(decoded.getExpiresAt()).isEqualTo(token.expiresAt());
        assertThat(Duration.between(decoded.getIssuedAt(), decoded.getExpiresAt())).isEqualTo(Duration.ofHours(1));
        mvc.perform(get(TEST_PATH + "/trainer").contextPath(PREFIX)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId(Role.TRAINER)))
                .andExpect(jsonPath("$.createdAt").value("2026-12-23T05:00:00Z"));
    }

    @Test
    void invalidBodyIncludesFieldErrors() throws Exception {
        mvc.perform(authenticated(body("""
                {"name":"","exercise":"SQUAT"}
                """)).contextPath(PREFIX))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("name"))
                .andExpect(jsonPath("$.fieldErrors[0].message").isNotEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"name\":\"예시\",\"exercise\":\"RUN\"}", "{\"name\":\"예시\",\"exercise\":0}"})
    void invalidJsonOrEnumIsBadRequest(String json) throws Exception {
        assertError(authenticated(body(json)), 400, "INVALID_INPUT");
    }

    @Test
    void unsupportedContentTypeIsBadRequest() throws Exception {
        assertError(authenticated(post(TEST_PATH + "/items")
                .contentType(MediaType.TEXT_PLAIN).content("plain text")), 400, "INVALID_INPUT");
    }

    @Test
    void invalidPathTypeIsBadRequest() throws Exception {
        assertError(authenticated(get(TEST_PATH + "/items/abc")), 400, "INVALID_INPUT");
    }

    @Test
    void invalidQueryTypeIsBadRequest() throws Exception {
        assertError(authenticated(get(TEST_PATH + "/items").param("value", "abc")), 400, "INVALID_INPUT");
    }

    @Test
    void missingParameterIsBadRequest() throws Exception {
        assertError(authenticated(get(TEST_PATH + "/items")), 400, "INVALID_INPUT");
    }

    @Test
    void invalidParameterIncludesFieldErrors() throws Exception {
        mvc.perform(authenticated(get(TEST_PATH + "/items").param("value", "0")).contextPath(PREFIX))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("value"))
                .andExpect(jsonPath("$.fieldErrors[0].message").isNotEmpty());
    }

    @Test
    void apiExceptionSuppliesStatusAndCode() throws Exception {
        assertError(authenticated(get(TEST_PATH + "/conflict")), 409, "TEST_CONFLICT");
    }

    @Test
    void internalErrorHidesExceptionMessage() throws Exception {
        mvc.perform(authenticated(get(TEST_PATH + "/unexpected")).contextPath(PREFIX))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("""
                        {"code":"INTERNAL_ERROR","message":"서버 오류가 발생했습니다.","fieldErrors":[]}
                        """));
    }

    @Test
    void wrongMethodReturns405() throws Exception {
        assertError(authenticated(post(TEST_PATH + "/trainer")), 405, "METHOD_NOT_ALLOWED");
    }

    @Test
    void unknownRouteReturns404() throws Exception {
        assertError(authenticated(get(TEST_PATH + "/missing")), 404, "NOT_FOUND");
    }

    @Test
    void cursorPageIncludesEmptyItemsAndNullCursor() throws Exception {
        mvc.perform(authenticated(get(TEST_PATH + "/page")).contextPath(PREFIX))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[],\"nextCursor\":null}"));
    }

    @Test
    void invalidCursorReturns400() throws Exception {
        assertError(authenticated(get(TEST_PATH + "/page").param("cursor", "!")), 400, "INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 51})
    void outOfRangeSizeReturns400(int size) throws Exception {
        assertError(authenticated(get(TEST_PATH + "/page").param("size", Integer.toString(size))),
                400, "INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {ALLOWED_ORIGIN, APP_ORIGIN})
    void corsAllowsConfiguredOriginAndAuthorizationHeader(String origin) throws Exception {
        mvc.perform(preflight(origin).contextPath(PREFIX))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, HttpHeaders.AUTHORIZATION));
    }

    @Test
    void corsRejectsOtherOrigins() throws Exception {
        assertError(preflight("http://localhost:4000"), 403, "FORBIDDEN");
    }

    private JwtTokenProvider.IssuedToken token(Role role) {
        UUID sessionId = UUID.randomUUID();
        jdbc.update("INSERT INTO auth_sessions VALUES (?, ?, now(), now() + interval '1 day')",
                sessionId, userId(role));
        return tokens.issue(userId(role), role, sessionId, Instant.now().plus(Duration.ofDays(1)));
    }

    private long userId(Role role) {
        String email = role == Role.MEMBER ? "member1@example.com" : "trainer1@example.com";
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private void assertError(MockHttpServletRequestBuilder request, int statusCode, String code) throws Exception {
        mvc.perform(request.contextPath(PREFIX))
                .andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors").isEmpty());
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token(Role.TRAINER).accessToken());
    }

    private static MockHttpServletRequestBuilder body(String json) {
        return post(TEST_PATH + "/items").contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static MockHttpServletRequestBuilder preflight(String origin) {
        return options(TEST_PATH + "/trainer")
                .header(HttpHeaders.ORIGIN, origin)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.AUTHORIZATION);
    }

    @RestController
    @RequestMapping("/test")
    static class TestController {
        @GetMapping("/trainer")
        @PreAuthorize("hasRole('TRAINER')")
        TestResponse trainer(@AuthenticationPrincipal Jwt jwt) {
            return new TestResponse(Long.parseLong(jwt.getSubject()), Instant.parse("2026-12-23T05:00:00Z"));
        }

        @PostMapping("/items")
        TestInput create(@Valid @RequestBody TestInput input) {
            return input;
        }

        @GetMapping("/items/{id}")
        long item(@PathVariable long id) {
            return id;
        }

        @GetMapping("/items")
        int items(@RequestParam @Min(1) int value) {
            return value;
        }

        @GetMapping("/page")
        CursorPage<String> page(@RequestParam(required = false) Integer size,
                                @RequestParam(required = false) String cursor) {
            Cursors.resolveSize(size);
            if (cursor != null) {
                Cursors.decode(cursor);
            }
            return new CursorPage<>(List.of(), null);
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ApiException(HttpStatus.CONFLICT, "TEST_CONFLICT", "현재 상태에서 할 수 없습니다.");
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException("internal detail");
        }
    }

    record TestInput(@NotBlank String name, Exercise exercise) {}
    record TestResponse(long userId, Instant createdAt) {}
}
