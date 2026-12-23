package com.samgim.auth;

import java.time.Instant;
import java.time.ZoneOffset;

import com.samgim.common.ApiException;
import com.samgim.common.InvalidInput;
import com.samgim.common.Role;
import com.samgim.trainer.TrainerDirectory;
import com.samgim.user.User;
import com.samgim.user.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 이메일 가입과 카카오 가입이 함께 쓰는 계정 만들기. */
@Component
class NewAccounts {
    private final UserRepository users;
    private final TrainerDirectory trainers;
    private final JdbcClient jdbc;
    private final String termsVersion;
    private final String privacyVersion;

    NewAccounts(UserRepository users, TrainerDirectory trainers, JdbcClient jdbc,
                @Value("${app.terms-version}") String termsVersion,
                @Value("${app.privacy-version}") String privacyVersion) {
        this.users = users;
        this.trainers = trainers;
        this.jdbc = jdbc;
        this.termsVersion = termsVersion;
        this.privacyVersion = privacyVersion;
    }

    void requireCurrentAgreements(AccountInput.Agreements agreements) {
        if (!termsVersion.equals(agreements.termsVersion()) || !privacyVersion.equals(agreements.privacyVersion())) {
            throw InvalidInput.field("agreements", "약관이 바뀌었어요. 다시 확인해 주세요.");
        }
    }

    /** 트랜잭션 안에서 부른다. */
    User create(String email, String passwordHash, String kakaoId, String name, Role role) {
        if (users.existsByEmail(email)) {
            throw emailAlreadyUsed();
        }
        Instant now = Instant.now();
        User user;
        try {
            user = users.saveAndFlush(new User(email, passwordHash, kakaoId, name, role, now));
        } catch (DataIntegrityViolationException exception) {
            // 미리 조회한 뒤에 같은 계정이 먼저 저장된 경우다.
            throw String.valueOf(exception.getMostSpecificCause().getMessage()).contains("kakao_id")
                    ? kakaoAlreadyLinked() : emailAlreadyUsed();
        }
        if (role == Role.TRAINER) {
            trainers.createProfile(user.getId());
        }
        jdbc.sql("""
                INSERT INTO user_agreements (user_id, terms_version, privacy_version, agreed_at)
                VALUES (:userId, :terms, :privacy, :now)
                """)
                .param("userId", user.getId())
                .param("terms", termsVersion)
                .param("privacy", privacyVersion)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
        return user;
    }

    static ApiException emailAlreadyUsed() {
        return new ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_USED", "이미 가입한 이메일이에요.");
    }

    static ApiException kakaoAlreadyLinked() {
        return new ApiException(HttpStatus.CONFLICT, "KAKAO_ALREADY_LINKED", "이미 연결된 카카오 계정이에요.");
    }
}
