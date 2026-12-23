package com.samgim.support;

import java.util.UUID;

import com.samgim.common.JwtTokenProvider;
import com.samgim.common.Role;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
        registry.add("CORS_ALLOWED_ORIGIN", () -> "http://localhost:3000");
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected JwtTokenProvider tokens;
    @Autowired protected JdbcTemplate jdbc;

    protected ResultActions perform(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return mvc.perform(request.contextPath(PREFIX));
    }

    protected ResultActions as(String email, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        Role role = Role.valueOf(jdbc.queryForObject("SELECT role FROM users WHERE email = ?", String.class, email));
        String token = tokens.issue(userId(email), role).accessToken();
        return perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    protected JsonNode body(ResultActions response) throws Exception {
        return mapper.readTree(response.andReturn().getResponse().getContentAsByteArray());
    }

    protected long userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    protected static ResultActions assertError(ResultActions response, int statusCode, String code) throws Exception {
        return response.andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code));
    }

    protected static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
