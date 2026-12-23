package com.samgim.admin;

import com.samgim.common.CursorPage;
import com.samgim.trainer.ApprovalStatus;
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
class AdminTrainerController {
    private final AdminTrainerService trainers;

    AdminTrainerController(AdminTrainerService trainers) {
        this.trainers = trainers;
    }

    @GetMapping("/admin/trainers")
    CursorPage<AdminTrainerResponse> list(@RequestParam(required = false) ApprovalStatus approvalStatus,
                                          @RequestParam(required = false) String applicationCode,
                                          @RequestParam(required = false) Integer size,
                                          @RequestParam(required = false) String cursor) {
        return trainers.list(approvalStatus, applicationCode, size, cursor);
    }

    @GetMapping("/admin/trainers/{trainerId}")
    AdminTrainerResponse detail(@PathVariable long trainerId) {
        return trainers.detail(trainerId);
    }

    @PostMapping("/admin/trainers/{trainerId}/approval")
    AdminTrainerResponse decide(@AuthenticationPrincipal Jwt jwt, @PathVariable long trainerId,
                                @RequestBody JsonNode body) {
        return trainers.decide(Long.parseLong(jwt.getSubject()), trainerId, body);
    }
}
