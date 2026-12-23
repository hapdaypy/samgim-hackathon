package com.samgim.user;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import com.samgim.common.ApiException;
import com.samgim.common.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.http.HttpStatus;

@Entity
@Table(name = "users")
public class User {
    private static final DateTimeFormatter SUSPENSION_DATE =
            DateTimeFormatter.ofPattern("M월 d일").withZone(ZoneId.of("Asia/Seoul"));

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String email;

    private String passwordHash;

    @Column(length = 30, unique = true)
    private String kakaoId;

    @Column(nullable = false, length = 50)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountStatus accountStatus;

    private Instant suspendedAt;
    private Instant suspendedUntil;

    @Column(length = 500)
    private String suspensionReason;

    @Column(length = 500)
    private String warningReason;

    private Instant warnedAt;

    protected User() {}

    /** email은 정규화한 값이다. passwordHash와 kakaoId 중 하나는 있어야 한다. */
    public User(String email, String passwordHash, String kakaoId, String name, Role role, Instant createdAt) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.kakaoId = kakaoId;
        this.name = name;
        this.role = role;
        this.createdAt = createdAt;
        this.accountStatus = AccountStatus.ACTIVE;
    }

    /**
     * {@link #isSuspended}와 같은 조건의 SQL. alias는 users 테이블의 별칭이고 {@code :now}를 넣어야 한다.
     */
    public static String suspendedSql(String alias) {
        return "(%1$s.account_status = 'SUSPENDED' AND (%1$s.suspended_until IS NULL OR %1$s.suspended_until > :now))"
                .formatted(alias);
    }

    /** 저장된 상태가 SUSPENDED여도 기한이 지났으면 정지가 아니다. */
    public boolean isSuspended(Instant now) {
        return accountStatus == AccountStatus.SUSPENDED && (suspendedUntil == null || suspendedUntil.isAfter(now));
    }

    /** 본인임을 확인한 뒤에만 부른다. 문구에 정지 사유가 들어간다. */
    public void requireNotSuspended(Instant now) {
        if (!isSuspended(now)) {
            return;
        }
        String until = suspendedUntil == null ? "관리자가 풀 때" : SUSPENSION_DATE.format(suspendedUntil);
        String reason = suspensionReason == null ? "" : " 사유: " + suspensionReason;
        throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_SUSPENDED",
                until + "까지 이용이 제한된 계정이에요." + reason);
    }

    public void changePassword(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public void linkKakao(String kakaoId) {
        this.kakaoId = kakaoId;
    }

    public Long getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getKakaoId() {
        return kakaoId;
    }

    public String getName() {
        return name;
    }

    public Role getRole() {
        return role;
    }

    public String getWarningReason() {
        return warningReason;
    }

    public Instant getWarnedAt() {
        return warnedAt;
    }
}
