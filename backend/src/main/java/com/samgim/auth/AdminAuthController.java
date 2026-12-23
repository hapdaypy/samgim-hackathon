package com.samgim.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;

import com.samgim.common.StrictString;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
class AdminAuthController {
    private final AdminAuthService auth;

    AdminAuthController(AdminAuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/admin/auth/login")
    LoginResponse login(@Valid @RequestBody AdminLoginRequest request, HttpServletRequest http) {
        return auth.login(request.email(), request.password(), http.getRemoteAddr());
    }

    record AdminLoginRequest(
            @NotBlank(message = "이메일을 입력해 주세요.")
            @Email(message = "이메일 형식이 아닙니다.")
            @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
            @JsonDeserialize(using = StrictString.class)
            String email,
            @NotBlank(message = "비밀번호를 입력해 주세요.")
            @LoginRequest.BcryptLength
            @JsonDeserialize(using = StrictString.class)
            String password) {

        AdminLoginRequest {
            if (email != null) {
                email = email.trim().toLowerCase(Locale.ROOT);
            }
        }
    }
}
