package com.samgim.auth;

import com.samgim.common.Role;
import com.samgim.common.StrictString;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
class KakaoController {
    private static final String ROLES = "MEMBER|TRAINER";
    private static final String ROLE_MESSAGE = "역할은 MEMBER 또는 TRAINER여야 합니다.";

    private final KakaoService kakao;

    KakaoController(KakaoService kakao) {
        this.kakao = kakao;
    }

    @PostMapping("/auth/kakao")
    KakaoService.KakaoLoginResponse login(@Valid @RequestBody KakaoLoginRequest request) {
        return kakao.login(request.code(), request.redirectUri(), Role.valueOf(request.role()));
    }

    @PostMapping("/auth/kakao/signup")
    @ResponseStatus(HttpStatus.CREATED)
    LoginResponse signup(@Valid @RequestBody KakaoSignupRequest request) {
        return kakao.signup(Role.valueOf(request.role()), request.kakaoTicket(), request.verificationToken(),
                request.name(), request.agreements());
    }

    @PostMapping("/auth/kakao/link")
    LoginResponse link(@Valid @RequestBody KakaoLinkRequest request, HttpServletRequest servlet) {
        return kakao.link(Role.valueOf(request.role()), request.kakaoTicket(), request.password(),
                request.verificationToken(), servlet.getRemoteAddr());
    }

    record KakaoLoginRequest(
            @NotBlank(message = "인가 코드를 보내 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String code,
            @NotBlank(message = "redirectUri를 보내 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String redirectUri,
            @NotNull(message = "역할을 선택해 주세요.")
            @Pattern(regexp = ROLES, message = ROLE_MESSAGE)
            @JsonDeserialize(using = StrictString.class)
            String role) {}

    record KakaoSignupRequest(
            @NotNull(message = "역할을 선택해 주세요.")
            @Pattern(regexp = ROLES, message = ROLE_MESSAGE)
            @JsonDeserialize(using = StrictString.class)
            String role,
            @NotBlank(message = "카카오 로그인을 해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String kakaoTicket,
            @JsonDeserialize(using = StrictString.class)
            String verificationToken,
            @NotNull(message = "이름을 입력해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String name,
            @NotNull(message = "약관에 동의해 주세요.")
            @Valid
            AccountInput.Agreements agreements) {}

    record KakaoLinkRequest(
            @NotNull(message = "역할을 선택해 주세요.")
            @Pattern(regexp = ROLES, message = ROLE_MESSAGE)
            @JsonDeserialize(using = StrictString.class)
            String role,
            @NotBlank(message = "카카오 로그인을 해 주세요.")
            @JsonDeserialize(using = StrictString.class)
            String kakaoTicket,
            @LoginRequest.BcryptLength
            @JsonDeserialize(using = StrictString.class)
            String password,
            @JsonDeserialize(using = StrictString.class)
            String verificationToken) {}
}
