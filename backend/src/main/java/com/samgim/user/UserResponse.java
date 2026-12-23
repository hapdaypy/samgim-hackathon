package com.samgim.user;

import com.samgim.common.Role;

public record UserResponse(long id, String email, String name, Role role) {
    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getName(), user.getRole());
    }
}
