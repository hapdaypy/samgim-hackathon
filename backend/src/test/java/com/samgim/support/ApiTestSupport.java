package com.samgim.support;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.samgim.common.JwtTokenProvider;
import com.samgim.common.Role;
import com.samgim.auth.AuthSessions;
import com.samgim.auth.LoginResponse;
import com.samgim.trainer.ApprovalStatus;
import com.samgim.trainer.TrainerDirectory;
import com.samgim.user.User;
import com.samgim.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
public abstract class ApiTestSupport {
    protected static final String PREFIX = "/api/v1";
    private static final String JWT_SECRET = UUID.randomUUID().toString();

    // 캐시된 Spring 컨텍스트가 클래스 사이에 재사용되므로 컨테이너도 JVM이 끝날 때까지 유지한다.
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_USERNAME", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
        registry.add("JWT_SECRET", () -> JWT_SECRET);
        registry.add("CORS_ALLOWED_ORIGIN", () -> "http://localhost:3000, https://localhost");
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected JwtTokenProvider tokens;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected AuthSessions sessions;
    @Autowired protected UserRepository users;
    @Autowired protected TrainerDirectory trainerDirectory;
    @Autowired protected PlatformTransactionManager transactionManager;

    /** 도우미로 만든 사용자의 비밀번호. 데모 계정과 같은 해시다. */
    protected static final String PASSWORD = "password";
    private static final String PASSWORD_HASH = "$2b$10$FXUsvNGNKJep/i1vfnFonuXE1oybdxinmeKHhBOqya8QNQ0ym81IC";

    private final List<Long> createdTrainers = new ArrayList<>();

    // DB를 클래스끼리 함께 쓰므로, 만든 트레이너는 다른 테스트의 목록과 매칭에서 빠지게 한다.
    @AfterEach
    void hideCreatedTrainers() {
        createdTrainers.forEach(id -> jdbc.update("""
                UPDATE trainer_profiles SET approval_status = 'PENDING', rejection_reason = NULL, is_available = false
                WHERE user_id = ?
                """, id));
        createdTrainers.clear();
    }

    protected ResultActions perform(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return mvc.perform(request.contextPath(PREFIX));
    }

    protected ResultActions as(String email, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken(email)));
    }

    /** 새 세션을 만든다. 정지된 계정이면 403 예외가 난다. */
    protected LoginResponse openSession(String email) {
        return new TransactionTemplate(transactionManager)
                .execute(status -> sessions.open(users.findForUpdate(userId(email)).orElseThrow()));
    }

    protected String accessToken(String email) {
        return openSession(email).accessToken();
    }

    /** 만든 계정의 이메일을 돌려준다. */
    protected String createMember() {
        return createUser(Role.MEMBER).getEmail();
    }

    protected String createAdmin() {
        return createUser(Role.ADMIN).getEmail();
    }

    /** 승인된 트레이너. */
    protected String createTrainer() {
        return createTrainer(ApprovalStatus.APPROVED);
    }

    protected String createTrainer(ApprovalStatus approval) {
        var trainer = new TransactionTemplate(transactionManager).execute(status -> {
            var user = createUser(Role.TRAINER);
            trainerDirectory.createProfile(user.getId());
            return user;
        });
        createdTrainers.add(trainer.getId());
        setApproval(trainer.getEmail(), approval);
        return trainer.getEmail();
    }

    protected void setApproval(String email, ApprovalStatus approval) {
        jdbc.update("UPDATE trainer_profiles SET approval_status = ?, rejection_reason = ? WHERE user_id = ?",
                approval.name(), approval == ApprovalStatus.REJECTED ? "서류 확인 필요" : null, userId(email));
    }

    /** until이 null이면 관리자가 풀 때까지다. 세션은 지우지 않는다. */
    protected void suspend(String email, Instant until) {
        jdbc.update("""
                UPDATE users SET account_status = 'SUSPENDED', suspended_at = now(), suspended_until = ?,
                                 suspension_reason = '욕설을 확인했습니다.'
                WHERE email = ?
                """, until == null ? null : until.atOffset(ZoneOffset.UTC), email);
    }

    private User createUser(Role role) {
        String email = role.name().toLowerCase(Locale.ROOT) + "-" + UUID.randomUUID() + "@example.com";
        return users.saveAndFlush(new User(email, PASSWORD_HASH, null, "테스트", role, Instant.now()));
    }

    protected JsonNode body(ResultActions response) throws Exception {
        return mapper.readTree(response.andReturn().getResponse().getContentAsByteArray());
    }

    protected long userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    /** 무료로 두면 지갑 없이 요청할 수 있다. 크레딧과 상관없는 테스트가 부른다. */
    protected void freePrices() {
        jdbc.update("UPDATE trainer_profiles SET call_price = 0, feedback_price = 0");
    }

    /** 통화 요청 본문에 없는 clientRequestId와 credits를 채운다. */
    protected String callBody(String body) {
        var node = (ObjectNode) mapper.readTree(body);
        if (!node.has("clientRequestId")) {
            node.put("clientRequestId", UUID.randomUUID().toString());
        }
        if (!node.has("credits")) {
            node.put("credits", 0);
        }
        return node.toString();
    }

    /** 대화 요청 본문에 없는 credits를 채운다. */
    protected static ObjectNode withCredits(ObjectNode body) {
        if (!body.has("credits")) {
            body.put("credits", 0);
        }
        return body;
    }

    protected static ResultActions assertError(ResultActions response, int statusCode, String code) throws Exception {
        return response.andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code));
    }

    protected static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
