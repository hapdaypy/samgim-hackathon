package com.samgim.auth;

import com.samgim.common.StrictString;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
class AuthController {
    private final AuthService auth;
    private final AuthSessions sessions;

    AuthController(AuthService auth, AuthSessions sessions) {
        this.auth = auth;
        this.sessions = sessions;
    }

    @PostMapping("/auth/login")
    LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest servlet) {
        return auth.login(request, servlet.getRemoteAddr());
    }

    @PostMapping("/auth/refresh")
    LoginResponse refresh(@Valid @RequestBody RefreshTokenRequest request) {
        return sessions.refresh(request.refreshToken());
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@Valid @RequestBody RefreshTokenRequest request) {
        sessions.logout(request.refreshToken());
    }

    record RefreshTokenRequest(
            @JsonDeserialize(using = StrictString.class)
            @NotBlank(message = "갱신 토큰을 보내 주세요.") String refreshToken) {}
}
