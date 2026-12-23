package com.samgim;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.samgim.common.Cursors;
import com.samgim.common.JwtTokenProvider;
import com.samgim.common.Role;
import com.samgim.realtime.Connections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class StageOneIntegrationTest {
    private static final String PREFIX = "/api/v1";
    private static final String LOGIN = PREFIX + "/auth/login";
    private static final String ME = PREFIX + "/users/me";
    private static final String TRAINERS = PREFIX + "/trainers";
    private static final String AVAILABILITY = TRAINERS + "/me/availability";
    private static final String MEMBER = "member1@example.com";
    private static final String SQUAT_TRAINER = "trainer1@example.com";
    private static final String OFFLINE_TRAINER = "trainer2@example.com";
    private static final String NO_BIO_TRAINER = "trainer3@example.com";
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
        registry.add("CORS_ALLOWED_ORIGIN", () -> "http://localhost:3000");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtTokenProvider tokens;
    @Autowired JwtDecoder decoder;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean Connections connections;

    @BeforeEach
    void connectTrainers() {
        when(connections.onlineUserIds())
                .thenReturn(Set.of(userId(SQUAT_TRAINER), userId(OFFLINE_TRAINER), userId(NO_BIO_TRAINER)));
    }

    @Test
    void loginIssuesTokenAndHidesTheReasonForInvalidCredentials() throws Exception {
        long memberId = userId(MEMBER);
        JsonNode response = body(login(MEMBER, "password")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(memberId))
                .andExpect(jsonPath("$.user.email").value(MEMBER))
                .andExpect(jsonPath("$.user.name").value("김회원"))
                .andExpect(jsonPath("$.user.role").value("MEMBER"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist()));
        var token = decoder.decode(response.get("accessToken").asString());
        assertThat(token.getSubject()).isEqualTo(Long.toString(memberId));
        assertThat(token.getExpiresAt()).isEqualTo(Instant.parse(response.get("expiresAt").asString()));

        JsonNode wrongPassword = body(assertError(login(MEMBER, "incorrect"), 401, "INVALID_CREDENTIALS"));
        JsonNode unknownEmail = body(assertError(login("unknown@example.com", "password"), 401, "INVALID_CREDENTIALS"));
        assertThat(unknownEmail).isEqualTo(wrongPassword);
        assertThat(wrongPassword.get("fieldErrors").isEmpty()).isTrue();
    }

    @Test
    void meRequiresATokenAndUsesTheCommonErrorFormat() throws Exception {
        assertError(perform(get(ME)), 401, "UNAUTHORIZED")
                .andExpect(content().json("""
                        {"code":"UNAUTHORIZED","message":"인증이 필요합니다.","fieldErrors":[]}
                        """));
    }

    @Test
    void filtersTrainersByExerciseWithSpecialtiesInEnumOrder() throws Exception {
        memberRequest(get(TRAINERS).param("exercise", "SQUAT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(userId(SQUAT_TRAINER)))
                .andExpect(jsonPath("$.items[0].specialties", contains("SQUAT", "DEADLIFT")))
                .andExpect(jsonPath("$.items[1].id").value(userId(NO_BIO_TRAINER)))
                .andExpect(jsonPath("$.items[1].specialties", contains("SQUAT", "BENCH_PRESS")))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void walksAllTrainersOnceWithSizeOne() throws Exception {
        List<Long> expected = jdbc.queryForList("SELECT user_id FROM trainer_profiles ORDER BY user_id", Long.class);
        List<Long> visited = new ArrayList<>();
        String cursor = null;
        for (int index = 0; index < expected.size(); index++) {
            var request = get(TRAINERS).param("size", "1");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(memberRequest(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1)));
            long id = page.get("items").get(0).get("id").asLong();
            visited.add(id);
            if (index < expected.size() - 1) {
                cursor = page.get("nextCursor").asString();
                assertThat(cursor).isEqualTo(Cursors.encode(Long.toString(id)));
            } else {
                assertThat(page.get("nextCursor").isNull()).isTrue();
            }
        }
        assertThat(visited).containsExactlyElementsOf(expected);
    }

    @Test
    void membersCannotChangeAvailability() throws Exception {
        assertError(memberRequest(availabilityRequest("{\"available\":true}")), 403, "FORBIDDEN");
    }

    @Test
    void enablingAvailabilityUpdatesTheTrainerList() throws Exception {
        long id = userId(OFFLINE_TRAINER);
        var filtered = get(TRAINERS).param("exercise", "BENCH_PRESS").param("callStatus", "OFFLINE");
        memberRequest(filtered)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].callStatus").value("OFFLINE"));

        try {
            trainerRequest(availabilityRequest("{\"available\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"available\":true,\"callStatus\":\"AVAILABLE\"}"));

            memberRequest(get(TRAINERS).param("exercise", "BENCH_PRESS").param("callStatus", "AVAILABLE"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(id))
                    .andExpect(jsonPath("$.items[0].callStatus").value("AVAILABLE"));
        } finally {
            jdbc.update("UPDATE trainer_profiles SET is_available = false WHERE user_id = ?", id);
        }
    }

    @Test
    void loginTrimsAndLowercasesEmail() throws Exception {
        login("  MEMBER1@EXAMPLE.COM  ", "password")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(MEMBER));
    }

    @Test
    void loginRejectsInvalidEmailAndPasswordFields() throws Exception {
        assertError(login("not-an-email", "password"), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("email"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("이메일 형식이 아닙니다."));
        String longEmail = "a".repeat(64) + "@" + ("b".repeat(45) + ".").repeat(5) + "com";
        assertError(login(longEmail, "password"), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("email"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("이메일은 255자 이하여야 합니다."));
        assertError(login(MEMBER, "가".repeat(25)), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("password"));
        assertError(login(MEMBER, "가".repeat(24)), 401, "INVALID_CREDENTIALS");
        assertError(perform(json(post(LOGIN), "{}")), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItems("email", "password")));
    }

    @Test
    void meReturnsTheAccountFromTheLoginToken() throws Exception {
        var login = body(login(MEMBER, "password").andExpect(status().isOk()));
        var me = body(perform(withToken(get(ME).param("id", Long.toString(userId(SQUAT_TRAINER))),
                login.get("accessToken").asString())).andExpect(status().isOk()));
        assertThat(me).isEqualTo(login.get("user"));
    }

    @Test
    void meRejectsAValidTokenForAMissingUser() throws Exception {
        assertError(perform(withToken(get(ME), tokens.issue(Long.MAX_VALUE, Role.MEMBER, UUID.randomUUID(),
                Instant.now().plusSeconds(60)).accessToken())),
                401, "UNAUTHORIZED");
    }

    @Test
    void filtersByCallStatus() throws Exception {
        memberRequest(get(TRAINERS).param("callStatus", "AVAILABLE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].callStatus", contains("AVAILABLE", "AVAILABLE")));
        memberRequest(get(TRAINERS).param("callStatus", "OFFLINE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(userId(OFFLINE_TRAINER)))
                .andExpect(jsonPath("$.items[0].callStatus").value("OFFLINE"));
        memberRequest(get(TRAINERS).param("callStatus", "BUSY"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[],\"nextCursor\":null}"));
    }

    @Test
    void trainersWhoAreNotConnectedAreOffline() throws Exception {
        when(connections.onlineUserIds()).thenReturn(Set.of());

        memberRequest(get(TRAINERS).param("callStatus", "AVAILABLE"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[],\"nextCursor\":null}"));
        memberRequest(get(TRAINERS).param("callStatus", "OFFLINE"))
                .andExpect(jsonPath("$.items[*].callStatus", contains("OFFLINE", "OFFLINE", "OFFLINE")));
        memberRequest(get(TRAINERS + "/{id}", userId(SQUAT_TRAINER)))
                .andExpect(jsonPath("$.callStatus").value("OFFLINE"));
    }

    @Test
    void rejectsInvalidTrainerFiltersAndCursors() throws Exception {
        assertError(memberRequest(get(TRAINERS).param("exercise", "RUN")), 400, "INVALID_INPUT");
        assertError(memberRequest(get(TRAINERS).param("callStatus", "UNKNOWN")), 400, "INVALID_INPUT");
        assertError(memberRequest(get(TRAINERS).param("cursor", "!")), 400, "INVALID_INPUT");
        assertError(memberRequest(get(TRAINERS).param("cursor", Cursors.encode("abc"))), 400, "INVALID_INPUT");
    }

    @Test
    void trainerDetailRejectsMemberIdsMissingIdsAndText() throws Exception {
        long id = userId(NO_BIO_TRAINER);
        memberRequest(get(TRAINERS + "/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("정코치"))
                .andExpect(jsonPath("$.bio").value(nullValue()))
                .andExpect(jsonPath("$.specialties", contains("SQUAT", "BENCH_PRESS")))
                .andExpect(jsonPath("$.callStatus").value("AVAILABLE"));
        assertError(memberRequest(get(TRAINERS + "/{id}", userId(MEMBER))), 404, "NOT_FOUND");
        assertError(memberRequest(get(TRAINERS + "/{id}", Long.MAX_VALUE)), 404, "NOT_FOUND");
        assertError(memberRequest(get(TRAINERS + "/abc")), 400, "INVALID_INPUT");
    }

    @Test
    @Transactional
    void trainerWithNoSpecialtiesReturnsAnEmptyList() throws Exception {
        long id = userId(NO_BIO_TRAINER);
        jdbc.update("DELETE FROM trainer_specialties WHERE user_id = ?", id);
        memberRequest(get(TRAINERS + "/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specialties").isEmpty());
    }

    @Test
    void availabilityRequiresARequestBody() throws Exception {
        assertError(trainerRequest(put(AVAILABILITY)), 400, "INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"available\":null}"})
    void availabilityRequiresANonNullField(String request) throws Exception {
        assertError(trainerRequest(availabilityRequest(request)), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("available"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"available\":\"true\"}", "{\"available\":1}"})
    void availabilityRejectsNonBooleanValues(String request) throws Exception {
        assertError(trainerRequest(availabilityRequest(request)), 400, "INVALID_INPUT");
    }

    private ResultActions login(String email, String password) throws Exception {
        String role = email.trim().toLowerCase(Locale.ROOT).startsWith("trainer") ? "TRAINER" : "MEMBER";
        String request = mapper.createObjectNode().put("email", email).put("password", password).put("role", role)
                .toString();
        return perform(json(post(LOGIN), request));
    }

    private ResultActions memberRequest(MockHttpServletRequestBuilder request) throws Exception {
        return perform(withToken(request, token(MEMBER, Role.MEMBER)));
    }

    private ResultActions trainerRequest(MockHttpServletRequestBuilder request) throws Exception {
        return perform(withToken(request, token(OFFLINE_TRAINER, Role.TRAINER)));
    }

    private String token(String email, Role role) {
        UUID sessionId = UUID.randomUUID();
        jdbc.update("INSERT INTO auth_sessions VALUES (?, ?, now(), now() + interval '1 day')",
                sessionId, userId(email));
        return tokens.issue(userId(email), role, sessionId, Instant.now().plusSeconds(86_400)).accessToken();
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.contextPath(PREFIX));
    }

    private JsonNode body(ResultActions response) throws Exception {
        return mapper.readTree(response.andReturn().getResponse().getContentAsByteArray());
    }

    private long userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static ResultActions assertError(ResultActions response, int statusCode, String code) throws Exception {
        return response.andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code));
    }

    private static MockHttpServletRequestBuilder availabilityRequest(String body) {
        return json(put(AVAILABILITY), body);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
}
