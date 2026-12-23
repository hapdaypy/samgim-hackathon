package com.samgim.auth;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;

import com.samgim.common.ApiException;
import com.samgim.common.InvalidInput;
import com.samgim.common.Role;
import com.samgim.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class KakaoService {
    private static final Duration TICKET_LIFETIME = Duration.ofMinutes(30);

    private final KakaoClient kakao;
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AuthSessions sessions;
    private final EmailVerifications verifications;
    private final NewAccounts accounts;
    private final PasswordCheck passwords;
    private final SignupBans bans;
    private final CleanupJobs jobs;
    private final TransactionTemplate transaction;

    KakaoService(KakaoClient kakao, JdbcClient jdbc, UserRepository users, AuthSessions sessions,
                 EmailVerifications verifications, NewAccounts accounts, PasswordCheck passwords, SignupBans bans,
                 CleanupJobs jobs, PlatformTransactionManager transactionManager) {
        this.kakao = kakao;
        this.jdbc = jdbc;
        this.users = users;
        this.sessions = sessions;
        this.verifications = verifications;
        this.accounts = accounts;
        this.passwords = passwords;
        this.bans = bans;
        this.jobs = jobs;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    KakaoLoginResponse login(String code, String redirectUri, Role role) {
        if (!kakao.allows(redirectUri)) {
            throw InvalidInput.field("redirectUri", "허용하지 않은 주소입니다.");
        }
        // 카카오를 기다리는 동안에는 트랜잭션을 열지 않는다.
        var profile = kakao.fetchProfile(code, redirectUri);
        return transaction.execute(status -> {
            var linked = users.findByKakaoIdForUpdate(profile.kakaoId());
            if (linked.isPresent()) {
                requireRole(linked.get().getRole(), role);
                return new KakaoLoginResponse(Result.LOGGED_IN, sessions.open(linked.get()), null, null, null);
            }
            bans.requireNotBanned(profile.email(), profile.kakaoId());
            var sameEmail = profile.email() == null ? null : users.findByEmail(profile.email()).orElse(null);
            if (sameEmail == null) {
                return new KakaoLoginResponse(Result.SIGNUP_REQUIRED, null, issueTicket(profile),
                        profile.email(), profile.name());
            }
            // 관리자 계정이 있다는 것은 알려주지 않는다. 연결은 비밀번호 실패와 같은 401이 된다.
            if (sameEmail.getRole() != Role.ADMIN) {
                requireRole(sameEmail.getRole(), role);
            }
            return new KakaoLoginResponse(Result.LINK_REQUIRED, null, issueTicket(profile), profile.email(), null);
        });
    }

    LoginResponse signup(Role role, String ticket, String verificationToken, String name,
                         AccountInput.Agreements agreements) {
        String stripped = AccountInput.requireName(name);
        accounts.requireCurrentAgreements(agreements);
        var peeked = ticket(ticket, "");
        if (peeked.email() == null && verificationToken == null) {
            throw InvalidInput.field("verificationToken", "이메일 인증을 해 주세요.");
        }
        if (peeked.email() != null && verificationToken != null) {
            throw InvalidInput.field("verificationToken", "카카오 이메일이 있으면 보낼 수 없습니다.");
        }
        return orUnavailable(transaction.execute(status -> {
            jobs.lockKakao(peeked.kakaoId());
            var locked = ticket(ticket, " FOR UPDATE");
            String email = locked.email() != null ? locked.email()
                    : verifications.lock(verificationToken, EmailVerifications.Purpose.SIGNUP);
            bans.requireNotBanned(email, locked.kakaoId());
            if (users.existsByKakaoId(locked.kakaoId())) {
                throw NewAccounts.kakaoAlreadyLinked();
            }
            if (users.existsByEmail(email)) {
                throw NewAccounts.emailAlreadyUsed();
            }
            // 연결을 끊는 중이면 next_attempt_at을 당긴 것은 커밋하고 503을 낸다.
            if (!jobs.cancelUnlink(locked.kakaoId())) {
                return null;
            }
            var user = accounts.create(email, null, locked.kakaoId(), stripped, role);
            deleteTicket(ticket);
            if (verificationToken != null) {
                verifications.consume(verificationToken);
            }
            return sessions.open(user);
        }));
    }

    LoginResponse link(Role role, String ticket, String password, String verificationToken, String ip) {
        if ((password == null) == (verificationToken == null)) {
            throw InvalidInput.field("password", "비밀번호와 이메일 인증 중 하나만 보내 주세요.");
        }
        var peeked = ticket(ticket, "");
        String email = peeked.email();
        if (verificationToken != null) {
            String verified = verifications.peek(verificationToken, EmailVerifications.Purpose.SIGNUP);
            if (email != null && !email.equals(verified)) {
                throw EmailVerifications.invalidVerification();
            }
            email = verified;
        } else if (email == null) {
            throw InvalidInput.field("verificationToken", "이메일 인증을 해 주세요.");
        }
        String checkedHash = password == null ? null
                : passwords.verify(email, password, users.findByEmail(email), ip);
        String accountEmail = email;
        return orUnavailable(transaction.execute(status -> {
            jobs.lockKakao(peeked.kakaoId());
            var found = users.findByEmailForUpdate(accountEmail);
            var locked = ticket(ticket, " FOR UPDATE");
            if (verificationToken != null) {
                verifications.lock(verificationToken, EmailVerifications.Purpose.SIGNUP);
            }
            // 검사하는 동안 비밀번호가 바뀌었으면 연결하지 않는다.
            var user = found.filter(candidate -> candidate.getRole() != Role.ADMIN)
                    .filter(candidate -> checkedHash == null
                            || Objects.equals(checkedHash, candidate.getPasswordHash()))
                    .orElseThrow(PasswordCheck::invalidCredentials);
            requireRole(user.getRole(), role);
            user.requireNotSuspended(Instant.now());
            if (!locked.kakaoId().equals(user.getKakaoId())) {
                if (user.getKakaoId() != null || users.existsByKakaoId(locked.kakaoId())) {
                    throw NewAccounts.kakaoAlreadyLinked();
                }
                bans.requireNotBanned(null, locked.kakaoId());
                if (!jobs.cancelUnlink(locked.kakaoId())) {
                    return null;
                }
                user.linkKakao(locked.kakaoId());
                try {
                    users.flush();
                } catch (DataIntegrityViolationException exception) {
                    throw NewAccounts.kakaoAlreadyLinked();
                }
            }
            deleteTicket(ticket);
            if (verificationToken != null) {
                verifications.consume(verificationToken);
            }
            return sessions.open(user);
        }));
    }

    private static LoginResponse orUnavailable(LoginResponse response) {
        if (response == null) {
            throw KakaoClient.unavailable();
        }
        return response;
    }

    private static void requireRole(Role actual, Role requested) {
        if (actual != requested) {
            throw new ApiException(HttpStatus.CONFLICT, "ROLE_MISMATCH", "다른 역할로 가입한 계정이에요.");
        }
    }

    private String issueTicket(KakaoClient.Profile profile) {
        String ticket = SecretValues.random();
        jdbc.sql("""
                INSERT INTO kakao_tickets (token_hash, kakao_id, email, expires_at)
                VALUES (:hash, :kakaoId, :email, :expiresAt)
                """)
                .param("hash", SecretValues.hash(ticket))
                .param("kakaoId", profile.kakaoId())
                .param("email", profile.email())
                .param("expiresAt", Instant.now().plus(TICKET_LIFETIME).atOffset(ZoneOffset.UTC))
                .update();
        return ticket;
    }

    private Ticket ticket(String ticket, String lock) {
        return jdbc.sql("SELECT kakao_id, email FROM kakao_tickets WHERE token_hash = :hash AND expires_at > :now"
                        + lock)
                .param("hash", SecretValues.hash(ticket))
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .query((row, number) -> new Ticket(row.getString("kakao_id"), row.getString("email")))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_KAKAO_TICKET",
                        "카카오 로그인을 다시 해 주세요."));
    }

    private void deleteTicket(String ticket) {
        jdbc.sql("DELETE FROM kakao_tickets WHERE token_hash = :hash")
                .param("hash", SecretValues.hash(ticket))
                .update();
    }

    enum Result {
        LOGGED_IN,
        LINK_REQUIRED,
        SIGNUP_REQUIRED
    }

    record KakaoLoginResponse(Result result, LoginResponse session, String kakaoTicket, String email, String name) {}

    private record Ticket(String kakaoId, String email) {}
}
