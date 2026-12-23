package com.samgim.auth;

import java.time.Instant;

import com.samgim.common.Role;
import com.samgim.user.UserRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class AccountService {
    private final UserRepository users;
    private final AuthSessions sessions;
    private final EmailVerifications verifications;
    private final NewAccounts accounts;
    private final SignupBans bans;
    private final BCryptPasswordEncoder passwords;
    private final TransactionTemplate transaction;

    AccountService(UserRepository users, AuthSessions sessions, EmailVerifications verifications,
                   NewAccounts accounts, SignupBans bans, BCryptPasswordEncoder passwords,
                   PlatformTransactionManager transactionManager) {
        this.users = users;
        this.sessions = sessions;
        this.verifications = verifications;
        this.accounts = accounts;
        this.bans = bans;
        this.passwords = passwords;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    LoginResponse signup(Role role, String token, String password, String name, AccountInput.Agreements agreements) {
        AccountInput.requireNewPassword("password", password);
        String stripped = AccountInput.requireName(name);
        accounts.requireCurrentAgreements(agreements);
        String passwordHash = passwords.encode(password);
        return transaction.execute(status -> {
            String email = verifications.lock(token, EmailVerifications.Purpose.SIGNUP);
            bans.requireNotBanned(email, null);
            var user = accounts.create(email, passwordHash, null, stripped, role);
            verifications.consume(token);
            return sessions.open(user);
        });
    }

    LoginResponse resetPassword(String token, String newPassword) {
        AccountInput.requireNewPassword("newPassword", newPassword);
        String passwordHash = passwords.encode(newPassword);
        return transaction.execute(status -> {
            // 사용자 행, 인증 행 순서로 잠근다.
            var found = users.findByEmailForUpdate(
                    verifications.peek(token, EmailVerifications.Purpose.PASSWORD_RESET));
            verifications.lock(token, EmailVerifications.Purpose.PASSWORD_RESET);
            var user = found.filter(candidate -> candidate.getRole() != Role.ADMIN)
                    .orElseThrow(EmailVerifications::invalidVerification);
            user.requireNotSuspended(Instant.now());
            user.changePassword(passwordHash);
            sessions.deleteAll(user.getId());
            verifications.consume(token);
            return sessions.open(user);
        });
    }
}
