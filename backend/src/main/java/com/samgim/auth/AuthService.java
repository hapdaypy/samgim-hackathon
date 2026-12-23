package com.samgim.auth;

import com.samgim.common.ApiException;
import com.samgim.common.Role;
import com.samgim.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class AuthService {
    private final UserRepository users;
    private final AuthSessions sessions;
    private final PasswordCheck passwords;
    private final TransactionTemplate transaction;

    AuthService(UserRepository users, AuthSessions sessions, PasswordCheck passwords,
                PlatformTransactionManager transactionManager) {
        this.users = users;
        this.sessions = sessions;
        this.passwords = passwords;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    LoginResponse login(LoginRequest request, String ip) {
        var found = users.findByEmail(request.email());
        String passwordHash = passwords.verify(request.email(), request.password(), found, ip);

        return transaction.execute(status -> {
            // 검사하는 동안 비밀번호가 바뀌었거나 계정이 지워졌으면 세션을 만들지 않는다.
            var user = users.findForUpdate(found.orElseThrow().getId())
                    .filter(locked -> passwordHash.equals(locked.getPasswordHash()))
                    .orElseThrow(PasswordCheck::invalidCredentials);
            if (user.getRole() != Role.valueOf(request.role())) {
                throw new ApiException(HttpStatus.CONFLICT, "ROLE_MISMATCH", "다른 역할로 가입한 계정이에요.");
            }
            return sessions.open(user);
        });
    }
}
