package com.samgim.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.samgim.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 정지된 사람의 재가입 차단. 이메일과 카카오 회원번호는 HMAC 해시만 남긴다. */
@Component
public class SignupBans {
    private static final String ALGORITHM = "HmacSHA256";

    private final JdbcClient jdbc;
    private final SecretKeySpec key;

    SignupBans(JdbcClient jdbc, @Value("${app.ban-hash-secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32 || secret.isBlank()) {
            throw new IllegalArgumentException("BAN_HASH_SECRET은 UTF-8 기준 32바이트 이상이어야 합니다.");
        }
        this.jdbc = jdbc;
        this.key = new SecretKeySpec(bytes, ALGORITHM);
    }

    public String emailHash(String email) {
        return hash(Kind.EMAIL, email.trim().toLowerCase(Locale.ROOT));
    }

    public String kakaoHash(String kakaoId) {
        return hash(Kind.KAKAO, kakaoId);
    }

    /** 둘 중 하나라도 차단돼 있으면 true. 모르는 값은 null로 준다. */
    public boolean isBanned(String email, String kakaoId) {
        return email != null && isBanned(Kind.EMAIL, emailHash(email))
                || kakaoId != null && isBanned(Kind.KAKAO, kakaoHash(kakaoId));
    }

    /** 이메일이나 카카오의 주인임을 확인한 뒤에만 부른다. */
    public void requireNotBanned(String email, String kakaoId) {
        if (isBanned(email, kakaoId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_SUSPENDED", "이용이 제한되어 가입할 수 없어요.");
        }
    }

    /** 이미 차단돼 있으면 끝나는 시각이 늦은 쪽을 남긴다. */
    public void add(Kind kind, String valueHash, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO signup_bans (kind, value_hash, expires_at) VALUES (:kind, :hash, :expiresAt)
                ON CONFLICT (kind, value_hash)
                DO UPDATE SET expires_at = GREATEST(signup_bans.expires_at, excluded.expires_at)
                """)
                .param("kind", kind.name())
                .param("hash", valueHash)
                .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    private boolean isBanned(Kind kind, String valueHash) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM signup_bans
                               WHERE kind = :kind AND value_hash = :hash AND expires_at > :now)
                """)
                .param("kind", kind.name())
                .param("hash", valueHash)
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .query(Boolean.class)
                .single();
    }

    private String hash(Kind kind, String value) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal((kind.name() + ":" + value).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public enum Kind {
        EMAIL,
        KAKAO
    }
}
