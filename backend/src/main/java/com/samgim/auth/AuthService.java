package com.samgim.auth;

import java.time.Instant;
import java.util.UUID;

import com.samgim.common.ApiException;
import com.samgim.common.JwtTokenProvider;
import com.samgim.user.User;
import com.samgim.user.UserRepository;
import com.samgim.user.UserResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class AuthService {
    private final UserRepository users;
    private final JwtTokenProvider tokens;
    private final BCryptPasswordEncoder passwords;
    private final String dummyHash;

    AuthService(UserRepository users, JwtTokenProvider tokens, BCryptPasswordEncoder passwords) {
        this.users = users;
        this.tokens = tokens;
        this.passwords = passwords;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    LoginResponse login(LoginRequest request) {
        var user = users.findByEmail(request.email());
        String passwordHash = user.map(User::getPasswordHash).orElse(dummyHash);
        if (!passwords.matches(request.password(), passwordHash) || user.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                    "이메일 또는 비밀번호가 올바르지 않습니다.");
        }

        User authenticated = user.orElseThrow();
        var token = tokens.issue(authenticated.getId(), authenticated.getRole());
        return new LoginResponse(token.accessToken(), token.expiresAt(), UserResponse.from(authenticated));
    }

    record LoginResponse(String accessToken, Instant expiresAt, UserResponse user) {}
}
