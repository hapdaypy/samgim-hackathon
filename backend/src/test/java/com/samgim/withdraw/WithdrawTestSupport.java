package com.samgim.withdraw;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = "app.credit.test-charge-enabled=true")
abstract class WithdrawTestSupport extends RealtimeTestSupport {
    static final int PRICE = 1000;
    static final int WALLET = 100_000;
    static final String WITHDRAW = PREFIX + "/users/me/withdraw";
    static final String WITH_PASSWORD = "{\"password\": \"password\"}";
    // 파일 수를 세므로 동시에 도는 다른 테스트 JVM과 폴더를 나눈다.
    static final Path MEDIA = Path.of("build", "test-media-withdraw-" + UUID.randomUUID());

    @DynamicPropertySource
    static void media(DynamicPropertyRegistry registry) {
        registry.add("app.media.dir", MEDIA::toString);
    }

    // 다른 테스트 클래스가 남긴 것과 섞이지 않게 앞뒤로 비운다.
    @BeforeEach
    @AfterEach
    void removeWork() {
        for (String table : List.of("credit_entries", "credit_wallets", "reports", "reviews", "calls",
                "call_assignments", "call_requests", "feedback_messages", "feedback_threads", "videos",
                "analysis_measurements", "analyses", "cleanup_jobs", "signup_bans", "admin_audit_logs")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("UPDATE trainer_profiles SET is_available = false");
    }

    String member() {
        String member = createMember();
        jdbc.update("INSERT INTO credit_wallets (member_id, balance) VALUES (?, ?)", userId(member), WALLET);
        jdbc.update("""
                INSERT INTO credit_entries (kind, status, credits, member_id, client_charge_id, created_at, settled_at)
                VALUES ('CHARGE', 'DONE', ?, ?, ?, now(), now())
                """, WALLET, userId(member), UUID.randomUUID());
        return member;
    }

    String trainer() {
        String trainer = createTrainer();
        jdbc.update("""
                UPDATE trainer_profiles SET call_price = ?, feedback_price = ?, is_available = true,
                                            feedback_answer_limit = 3 WHERE user_id = ?
                """, PRICE, PRICE, userId(trainer));
        return trainer;
    }

    // ---- 요청 ----

    ResultActions withdraw(String email) throws Exception {
        return as(email, json(post(WITHDRAW), WITH_PASSWORD));
    }

    ResultActions withdrawWithoutLogin(String body) throws Exception {
        return perform(json(post(WITHDRAW), body));
    }

    static <T extends AbstractMockHttpServletRequestBuilder<T>> T bearer(T request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    static String ip() {
        var random = ThreadLocalRandom.current();
        return "10." + random.nextInt(256) + "." + random.nextInt(256) + "." + random.nextInt(256);
    }

    /** 확인을 마친 인증 토큰을 만든다. */
    String verification(String email, String purpose) {
        String token = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO email_verifications (email, purpose, code_hash, expires_at, verified_at, token_hash,
                                                 token_expires_at, created_at)
                VALUES (?, ?, 'x', now(), now(), ?, now() + interval '30 minutes', now() - interval '2 hours')
                """, email, purpose, sha256(token));
        return token;
    }

    static String tokenBody(String token) {
        return "{\"verificationToken\": \"%s\"}".formatted(token);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    long analysis(String member) throws Exception {
        String body = new ClassPathResource("analysis/squat-request.json").getContentAsString(StandardCharsets.UTF_8);
        return body(as(member, json(post(PREFIX + "/analyses"), body)).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    static AbstractMockHttpServletRequestBuilder<?> videoUpload() {
        byte[] mp4 = "\0\0\0\u0018ftypisom\0\0\2\0isommp41....video-data".getBytes(StandardCharsets.ISO_8859_1);
        return multipart(PREFIX + "/videos").file(new MockMultipartFile("file", "squat.mp4", null, mp4))
                .param("durationMs", "1000");
    }

    long video(String member) throws Exception {
        return body(as(member, videoUpload()).andExpect(status().isCreated())).get("id").asLong();
    }

    long thread(String member, String trainer, Long videoId, Long analysisId) throws Exception {
        var body = mapper.createObjectNode().put("clientMessageId", UUID.randomUUID().toString()).put("text", "질문")
                .put("trainerId", userId(trainer)).put("credits", PRICE)
                .put("videoId", videoId).put("analysisId", analysisId);
        return body(as(member, json(post(PREFIX + "/feedback-threads"), body.toString()))
                .andExpect(status().isCreated())).at("/thread/id").asLong();
    }

    long thread(String member, String trainer) throws Exception {
        return thread(member, trainer, null, null);
    }

    static String message() {
        return "{\"clientMessageId\": \"%s\", \"text\": \"이어서\"}".formatted(UUID.randomUUID());
    }

    /** 수락하고 답변해 트레이너에게 금액이 쌓인 대화. */
    void answer(String trainer, long threadId) throws Exception {
        as(trainer, post(PREFIX + "/feedback-threads/{id}/accept", threadId)).andExpect(status().isOk());
        as(trainer, json(post(PREFIX + "/feedback-threads/{id}/messages", threadId), message()))
                .andExpect(status().isCreated());
    }

    static String directBody(long trainerId) {
        return "{\"clientRequestId\": \"%s\", \"mode\": \"DIRECT\", \"trainerId\": %d, \"credits\": %d}"
                .formatted(UUID.randomUUID(), trainerId, PRICE);
    }

    long direct(String member, String trainer) throws Exception {
        return body(as(member, json(post(PREFIX + "/call-requests"), directBody(userId(trainer))))
                .andExpect(status().isCreated())).get("id").asLong();
    }

    long auto(String member) throws Exception {
        return body(as(member, json(post(PREFIX + "/call-requests"),
                "{\"clientRequestId\": \"%s\", \"mode\": \"AUTO\", \"credits\": %d}"
                        .formatted(UUID.randomUUID(), PRICE))).andExpect(status().isCreated())).get("id").asLong();
    }

    /** 지정 요청을 수락까지 진행해 만든 통화. */
    long call(String member, String trainer) throws Exception {
        long requestId = direct(member, trainer);
        as(trainer, post(PREFIX + "/call-requests/{id}/ready", requestId)).andExpect(status().isOk());
        return body(as(member, post(PREFIX + "/call-requests/{id}/accept", requestId))
                .andExpect(status().isOk())).get("callId").asLong();
    }

    void endCall(String email, long callId) throws Exception {
        as(email, post(PREFIX + "/calls/{id}/end", callId)).andExpect(status().isOk());
    }

    long pendingAssignment(long requestId) {
        return number("SELECT id FROM call_assignments WHERE call_request_id = ? AND status = 'PENDING'", requestId);
    }

    String assignedTrainer(long requestId) {
        return jdbc.queryForObject("""
                SELECT u.email FROM call_assignments a JOIN users u ON u.id = a.trainer_id
                WHERE a.call_request_id = ? AND a.status = 'PENDING'
                """, String.class, requestId);
    }

    // ---- 확인 ----

    long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    long balance(String member) {
        return number("SELECT balance FROM credit_wallets WHERE member_id = ?", userId(member));
    }

    /**
     * users를 참조하는 모든 외래 키 컬럼에 그 ID가 없는지 본다. information_schema에서 찾으므로 새 테이블이
     * 생겨도 빠지지 않는다.
     */
    void assertNoRowsFor(long userId) {
        var columns = jdbc.queryForList("""
                SELECT k.table_name, k.column_name
                FROM information_schema.referential_constraints r
                JOIN information_schema.key_column_usage k
                  ON k.constraint_schema = r.constraint_schema AND k.constraint_name = r.constraint_name
                JOIN information_schema.constraint_column_usage target
                  ON target.constraint_schema = r.unique_constraint_schema
                 AND target.constraint_name = r.unique_constraint_name
                WHERE target.table_name = 'users'
                """);
        assertThat(columns).hasSizeGreaterThanOrEqualTo(15);
        for (var column : columns) {
            String where = column.get("table_name") + "." + column.get("column_name");
            assertThat(number("SELECT count(*) FROM " + column.get("table_name") + " WHERE "
                    + column.get("column_name") + " = ?", userId)).as(where).isZero();
        }
        assertThat(number("SELECT count(*) FROM users WHERE id = ?", userId)).isZero();
    }

    /** 모든 테이블의 행 수. */
    Map<String, Long> rowCounts() {
        var counts = new TreeMap<String, Long>();
        for (String table : jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history'
                """, String.class)) {
            counts.put(table, number("SELECT count(*) FROM " + table));
        }
        return new LinkedHashMap<>(counts);
    }

    void runCleanup() {
        Object jobs = context.getBean("cleanupJobs");
        ReflectionTestUtils.invokeMethod(jobs, "runDue");
    }

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.context.ApplicationContext context;

    static final Duration TIMEOUT = Duration.ofSeconds(10);
}
