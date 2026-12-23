package com.samgim.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.samgim.common.ApiException;
import com.samgim.common.Role;
import com.samgim.user.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 이메일 인증번호와 확인 뒤의 verificationToken. */
@Component
public class EmailVerifications {
    public enum Purpose {
        SIGNUP,
        PASSWORD_RESET,
        WITHDRAW
    }

    private static final Duration CODE_LIFETIME = Duration.ofMinutes(5);
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(30);
    private static final Duration RESEND_GAP = Duration.ofSeconds(60);
    private static final Duration HOUR = Duration.ofHours(1);
    private static final int MAX_FAILURES = 5;
    private static final int EMAIL_HOURLY_LIMIT = 5;
    private static final int IP_HOURLY_LIMIT = 20;
    private static final String ALGORITHM = "HmacSHA256";

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final CodeMailer mailer;
    private final TransactionTemplate transaction;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();
    private final WindowCounter ipSends = new WindowCounter();

    EmailVerifications(JdbcClient jdbc, UserRepository users, CodeMailer mailer,
                       PlatformTransactionManager transactionManager,
                       @Value("${app.auth-code-secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32 || secret.isBlank()) {
            throw new IllegalArgumentException("AUTH_CODE_SECRET은 UTF-8 기준 32바이트 이상이어야 합니다.");
        }
        this.jdbc = jdbc;
        this.users = users;
        this.mailer = mailer;
        this.transaction = new TransactionTemplate(transactionManager);
        this.key = new SecretKeySpec(bytes, ALGORITHM);
    }

    /** email은 정규화한 값이다. */
    void send(String email, Purpose purpose, String ip) {
        String code = "%06d".formatted(random.nextInt(1_000_000));
        boolean deliver = transaction.execute(status -> {
            // 같은 이메일의 요청을 차례로 처리해야 횟수를 넘지 않는다.
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                    .param("key", "email-code:" + email)
                    .query((row, number) -> 0)
                    .single();
            Instant now = now();
            var recent = jdbc.sql("""
                    SELECT count(*) AS hour, count(*) FILTER (WHERE created_at > :gap) AS gap
                    FROM email_verifications WHERE email = :email AND created_at > :since
                    """)
                    .param("gap", now.minus(RESEND_GAP).atOffset(ZoneOffset.UTC))
                    .param("since", now.minus(HOUR).atOffset(ZoneOffset.UTC))
                    .param("email", email)
                    .query((row, number) -> row.getInt("gap") > 0 || row.getInt("hour") >= EMAIL_HOURLY_LIMIT)
                    .single();
            if (recent) {
                throw tooManyRequests();
            }
            countIp(ip);
            jdbc.sql("""
                    UPDATE email_verifications SET expires_at = :now
                    WHERE email = :email AND purpose = :purpose AND expires_at > :now
                    """)
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .param("email", email)
                    .param("purpose", purpose.name())
                    .update();
            jdbc.sql("""
                    INSERT INTO email_verifications (email, purpose, code_hash, expires_at, created_at)
                    VALUES (:email, :purpose, :hash, :expiresAt, :now)
                    """)
                    .param("email", email)
                    .param("purpose", purpose.name())
                    .param("hash", codeHash(purpose, email, code))
                    .param("expiresAt", now.plus(CODE_LIFETIME).atOffset(ZoneOffset.UTC))
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .update();
            // 보내지 않는 주소도 행은 똑같이 남겨 429가 나는 시점으로 가입 여부를 알 수 없게 한다.
            var user = users.findByEmail(email);
            return user.map(found -> found.getRole() != Role.ADMIN).orElse(purpose == Purpose.SIGNUP);
        });
        if (deliver) {
            mailer.send(email, code);
        }
    }

    Verified verify(String email, Purpose purpose, String code) {
        // 틀린 횟수가 롤백되지 않게 오류는 트랜잭션 밖에서 던진다.
        Verified verified = transaction.execute(status -> check(email, purpose, code));
        if (verified == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CODE", "인증번호를 확인해 주세요.");
        }
        return verified;
    }

    private Verified check(String email, Purpose purpose, String code) {
        var latest = jdbc.sql("""
                SELECT id, code_hash, failed_attempts, expires_at > :now AND verified_at IS NULL AS usable
                FROM email_verifications WHERE email = :email AND purpose = :purpose
                ORDER BY created_at DESC, id DESC LIMIT 1 FOR UPDATE
                """)
                .param("now", now().atOffset(ZoneOffset.UTC))
                .param("email", email)
                .param("purpose", purpose.name())
                .query((row, number) -> new Code(row.getLong("id"), row.getString("code_hash"),
                        row.getInt("failed_attempts"), row.getBoolean("usable")))
                .optional()
                .orElse(null);
        if (latest == null || !latest.usable() || latest.failures() >= MAX_FAILURES) {
            return null;
        }
        var user = users.findByEmail(email).orElse(null);
        boolean matches = MessageDigest.isEqual(latest.hash().getBytes(StandardCharsets.US_ASCII),
                codeHash(purpose, email, code).getBytes(StandardCharsets.US_ASCII));
        // 관리자에게는 번호를 보내지 않으므로 맞아도 받지 않는다.
        if (!matches || user != null && user.getRole() == Role.ADMIN) {
            jdbc.sql("UPDATE email_verifications SET failed_attempts = failed_attempts + 1 WHERE id = :id")
                    .param("id", latest.id())
                    .update();
            return null;
        }
        String token = SecretValues.random();
        Instant now = now();
        Instant expiresAt = now.plus(TOKEN_LIFETIME);
        jdbc.sql("""
                UPDATE email_verifications
                SET verified_at = :now, token_hash = :hash, token_expires_at = :expiresAt WHERE id = :id
                """)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("hash", SecretValues.hash(token))
                .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
                .param("id", latest.id())
                .update();
        var account = user == null ? null
                : new Account(user.getRole(), user.getPasswordHash() != null, user.getKakaoId() != null);
        return new Verified(token, expiresAt, account);
    }

    /** 토큰의 이메일. 잠그지 않으므로 쓰기 전에 {@link #lock}으로 다시 확인한다. */
    public String peek(String token, Purpose purpose) {
        return find(token, purpose, "");
    }

    /**
     * 토큰 행을 잠그고 이메일을 돌려준다. 맞지 않으면 400 INVALID_VERIFICATION이다.
     * 작업이 성공하는 트랜잭션에서 {@link #consume}을 부른다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String lock(String token, Purpose purpose) {
        return find(token, purpose, " FOR UPDATE");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(String token) {
        jdbc.sql("DELETE FROM email_verifications WHERE token_hash = :hash")
                .param("hash", SecretValues.hash(token))
                .update();
    }

    private String find(String token, Purpose purpose, String lock) {
        return jdbc.sql("""
                SELECT email FROM email_verifications
                WHERE token_hash = :hash AND purpose = :purpose AND token_expires_at > :now
                """ + lock)
                .param("hash", SecretValues.hash(token))
                .param("purpose", purpose.name())
                .param("now", now().atOffset(ZoneOffset.UTC))
                .query(String.class)
                .optional()
                .orElseThrow(EmailVerifications::invalidVerification);
    }

    static ApiException invalidVerification() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION", "이메일 인증을 다시 해 주세요.");
    }

    private void countIp(String ip) {
        synchronized (ipSends) {
            Instant now = Instant.now();
            if (ipSends.count(ip, now) >= IP_HOURLY_LIMIT) {
                throw tooManyRequests();
            }
            ipSends.add(ip, now, HOUR);
        }
    }

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    void purgeIpCounts() {
        synchronized (ipSends) {
            ipSends.purge(Instant.now());
        }
    }

    private static ApiException tooManyRequests() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS",
                "인증번호를 너무 자주 요청했어요. 잠시 뒤 다시 시도해 주세요.");
    }

    private String codeHash(Purpose purpose, String email, String code) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(
                    mac.doFinal((purpose.name() + ":" + email + ":" + code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    record Verified(String verificationToken, Instant expiresAt, Account account) {}

    record Account(Role role, boolean hasPassword, boolean kakaoLinked) {}

    private record Code(long id, String hash, int failures, boolean usable) {}
}
