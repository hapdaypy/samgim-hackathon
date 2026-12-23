package com.samgim.admin;

import com.samgim.common.CursorPage;
import com.samgim.user.AccountStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class AdminUserController {
    private final AdminUserService users;

    AdminUserController(AdminUserService users) {
        this.users = users;
    }

    @GetMapping("/admin/summary")
    AdminUserService.Summary summary() {
        return users.summary();
    }

    @GetMapping("/admin/users")
    CursorPage<AdminUserResponse> list(@RequestParam(required = false) AccountStatus accountStatus,
                                       @RequestParam(required = false) String email,
                                       @RequestParam(required = false) String role,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(required = false) Integer size,
                                       @RequestParam(required = false) String cursor) {
        return users.list(accountStatus, email, role, q, size, cursor);
    }

    @PostMapping("/admin/users/{userId}/suspend")
    AdminUserResponse suspend(@AuthenticationPrincipal Jwt jwt, @PathVariable long userId,
                              @RequestBody JsonNode body) {
        return users.suspend(Long.parseLong(jwt.getSubject()), userId, body);
    }

    @PostMapping("/admin/users/{userId}/unsuspend")
    AdminUserService.Unsuspended unsuspend(@AuthenticationPrincipal Jwt jwt, @PathVariable long userId,
                                           @RequestBody JsonNode body) {
        return users.unsuspend(Long.parseLong(jwt.getSubject()), userId, body);
    }
}
