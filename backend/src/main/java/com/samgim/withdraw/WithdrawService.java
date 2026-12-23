package com.samgim.withdraw;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;

import com.samgim.admin.ActiveWork;
import com.samgim.auth.EmailVerifications;
import com.samgim.auth.LoginAttempts;
import com.samgim.common.ApiException;
import com.samgim.common.InvalidInput;
import com.samgim.common.Role;
import com.samgim.user.User;
import com.samgim.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 본인 확인을 하고 한 트랜잭션에서 계정을 지운다. */
@Service
class WithdrawService {
    private final UserRepository users;
    private final JdbcClient jdbc;
    private final BCryptPasswordEncoder passwords;
    private final LoginAttempts attempts;
    private final EmailVerifications verifications;
    private final ActiveWork activeWork;
    private final AccountEraser eraser;
    private final TransactionTemplate transaction;

    WithdrawService(UserRepository users, JdbcClient jdbc, BCryptPasswordEncoder passwords, LoginAttempts attempts,
                    EmailVerifications verifications, ActiveWork activeWork, AccountEraser eraser,
                    PlatformTransactionManager transactionManager) {
        this.users = users;
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.attempts = attempts;
        this.verifications = verifications;
        this.activeWork = activeWork;
        this.eraser = eraser;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** userId는 로그인한 사용자다. 토큰 없이 부르면 null이고, 정지 계정만 인증 토큰으로 탈퇴할 수 있다. */
    void withdraw(Long userId, String password, String verificationToken, String ip) {
        if ((password == null) == (verificationToken == null)) {
            throw InvalidInput.field("password", "비밀번호와 이메일 인증 중 하나만 보내 주세요.");
        }
        User user;
        if (userId != null) {
            user = users.findById(userId).orElseThrow(WithdrawService::unauthorized);
            requireNotAdmin(user);
        } else {
            if (verificationToken == null) {
                throw unauthorized();
            }
            user = users.findByEmail(verifications.peek(verificationToken, EmailVerifications.Purpose.WITHDRAW))
                    .filter(found -> found.getRole() != Role.ADMIN)
                    .orElseThrow(WithdrawService::invalidVerification);
        }
        String checkedHash = password == null ? null : checkPassword(user, password, ip);
        long id = user.getId();
        transaction.executeWithoutResult(status -> erase(id, userId != null, checkedHash, verificationToken));
    }

    private void erase(long userId, boolean loggedIn, String checkedHash, String verificationToken) {
        activeWork.lock(userId);
        var account = jdbc.sql("SELECT u.email, u.password_hash, " + User.suspendedSql("u")
                        + " AS suspended FROM users u WHERE u.id = :id FOR UPDATE")
                .param("id", userId)
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .query((row, number) -> new Account(row.getString("email"), row.getString("password_hash"),
                        row.getBoolean("suspended")))
                .optional()
                // 그 사이에 탈퇴했다.
                .orElseThrow(WithdrawService::unauthorized);
        if (verificationToken != null) {
            String email = verifications.lock(verificationToken, EmailVerifications.Purpose.WITHDRAW);
            if (!email.equals(account.email())) {
                throw invalidVerification();
            }
        } else if (!Objects.equals(checkedHash, account.passwordHash())) {
            throw invalidCredentials();
        }
        // 로그인한 요청도 잠금을 기다리는 사이에 정지됐을 수 있고, 정지 계정은 세션이 없는 것과 같다.
        if (loggedIn == account.suspended()) {
            throw unauthorized();
        }
        // 인증 기록은 이메일로 함께 지우므로 토큰을 따로 쓰지 않는다.
        eraser.erase(userId);
    }

    /** 로그인, 카카오 연결과 실패 횟수를 합쳐 센다. 확인한 해시를 돌려준다. */
    private String checkPassword(User user, String password, String ip) {
        attempts.check(user.getEmail(), ip);
        String hash = user.getPasswordHash();
        if (hash == null || !passwords.matches(password, hash)) {
            attempts.fail(user.getEmail(), ip);
            throw invalidCredentials();
        }
        attempts.check(user.getEmail(), ip);
        return hash;
    }

    private static void requireNotAdmin(User user) {
        if (user.getRole() == Role.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다.");
        }
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                "이메일 또는 비밀번호가 올바르지 않습니다.");
    }

    private static ApiException invalidVerification() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION", "이메일 인증을 다시 해 주세요.");
    }

    private record Account(String email, String passwordHash, boolean suspended) {}
}
