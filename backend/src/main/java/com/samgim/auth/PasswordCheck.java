package com.samgim.auth;

import java.util.Optional;
import java.util.UUID;

import com.samgim.common.ApiException;
import com.samgim.common.Role;
import com.samgim.user.User;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/** 로그인과 카카오 연결의 비밀번호 확인. 실패 횟수 제한을 함께 건다. */
@Component
class PasswordCheck {
    private final BCryptPasswordEncoder passwords;
    private final LoginAttempts attempts;
    private final String dummyHash;

    PasswordCheck(BCryptPasswordEncoder passwords, LoginAttempts attempts) {
        this.passwords = passwords;
        this.attempts = attempts;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    /**
     * 맞으면 확인한 해시를 돌려준다. 호출자는 사용자 행을 잠근 뒤 해시가 그대로인지 다시 본다.
     * 계정이나 비밀번호가 없거나 관리자이면 틀린 것과 같다.
     */
    String verify(String email, String password, Optional<User> user, String ip) {
        attempts.check(email, ip);
        String hash = user.map(User::getPasswordHash).orElse(null);
        // 계정이나 비밀번호가 없어도 같은 시간이 걸리게 한 번은 비교한다.
        boolean matches = passwords.matches(password, hash == null ? dummyHash : hash);
        if (!matches || hash == null || user.orElseThrow().getRole() == Role.ADMIN) {
            attempts.fail(email, ip);
            throw invalidCredentials();
        }
        // 비교하는 동안 동시에 보낸 실패가 제한을 채웠으면 맞는 비밀번호도 막는다.
        attempts.check(email, ip);
        return hash;
    }

    static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                "이메일 또는 비밀번호가 올바르지 않습니다.");
    }
}
