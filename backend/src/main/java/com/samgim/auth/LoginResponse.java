package com.samgim.auth;

import java.time.Instant;

import com.samgim.user.UserResponse;

public record LoginResponse(String accessToken, Instant expiresAt, String refreshToken, Instant refreshExpiresAt,
                            UserResponse user) {}
