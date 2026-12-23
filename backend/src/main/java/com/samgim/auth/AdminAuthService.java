package com.samgim.auth;

import java.util.UUID;

import com.samgim.common.ApiException;
import com.samgim.common.Role;
import com.samgim.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class AdminAuthService {
    private final UserRepository users;
    private final AuthSessions sessions;
    private final BCryptPasswordEncoder passwords;
    private final TransactionTemplate transaction;
    private final LoginAttempts attempts;
    private final String dummyHash;

    AdminAuthService(UserRepository users, AuthSessions sessions, BCryptPasswordEncoder passwords,
                     PlatformTransactionManager transactionManager, LoginAttempts attempts) {
        this.attempts = attempts;
        this.users = users;
        this.sessions = sessions;
        this.passwords = passwords;
        this.transaction = new TransactionTemplate(transactionManager);
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    LoginResponse login(String email, String password, String ip) {
        attempts.check(email, ip);
        var found = users.findByEmail(email);
        String passwordHash = found.map(user -> user.getPasswordHash()).orElse(null);
        // 계정이 없어도 같은 시간이 걸리게 한 번은 비교한다.
        boolean matches = passwords.matches(password, passwordHash == null ? dummyHash : passwordHash);
        if (!matches || passwordHash == null || found.orElseThrow().getRole() != Role.ADMIN) {
            attempts.fail(email, ip);
            throw invalidCredentials();
        }
        // 비교하는 동안 제한이 찼으면 맞아도 들이지 않는다.
        attempts.check(email, ip);
        return transaction.execute(status -> {
            // 검사하는 동안 비밀번호가 교체됐으면 세션을 만들지 않는다.
            var user = users.findForUpdate(found.orElseThrow().getId())
                    .filter(locked -> passwordHash.equals(locked.getPasswordHash()))
                    .orElseThrow(AdminAuthService::invalidCredentials);
            return sessions.open(user);
        });
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                "이메일 또는 비밀번호가 올바르지 않습니다.");
    }
}
