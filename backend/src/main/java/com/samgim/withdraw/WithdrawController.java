package com.samgim.withdraw;

import com.samgim.common.StrictString;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
class WithdrawController {
    private final WithdrawService service;

    WithdrawController(WithdrawService service) {
        this.service = service;
    }

    /** 정지 계정은 토큰 없이도 부른다. 그때 jwt는 null이다. */
    @PostMapping("/users/me/withdraw")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@AuthenticationPrincipal Jwt jwt, @RequestBody WithdrawRequest request,
                  HttpServletRequest servlet) {
        service.withdraw(jwt == null ? null : Long.valueOf(jwt.getSubject()), request.password(),
                request.verificationToken(), servlet.getRemoteAddr());
    }

    record WithdrawRequest(
            @JsonDeserialize(using = StrictString.class) String password,
            @JsonDeserialize(using = StrictString.class) String verificationToken) {}
}
