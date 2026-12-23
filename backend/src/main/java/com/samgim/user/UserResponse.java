package com.samgim.user;

import java.time.Instant;

import com.samgim.common.Role;

public record UserResponse(long id, String email, String name, Role role, boolean hasPassword, boolean kakaoLinked,
                           Warning lastWarning) {
    public static UserResponse from(User user) {
        var warning = user.getWarnedAt() == null ? null : new Warning(user.getWarningReason(), user.getWarnedAt());
        return new UserResponse(user.getId(), user.getEmail(), user.getName(), user.getRole(),
                user.getPasswordHash() != null, user.getKakaoId() != null, warning);
    }

    public record Warning(String reason, Instant warnedAt) {}
}
