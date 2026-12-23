package com.samgim.admin;

import com.samgim.common.CursorPage;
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
class AdminReportController {
    private final AdminReportService reports;

    AdminReportController(AdminReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/admin/reports")
    CursorPage<AdminReportResponse> list(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) Long targetUserId,
                                         @RequestParam(required = false) String targetRole,
                                         @RequestParam(required = false) Integer size,
                                         @RequestParam(required = false) String cursor) {
        return reports.list(status, targetUserId, targetRole, size, cursor);
    }

    @GetMapping("/admin/reports/{reportId}")
    AdminReportResponse detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long reportId) {
        return reports.detail(Long.parseLong(jwt.getSubject()), reportId);
    }

    @GetMapping("/admin/reports/{reportId}/messages")
    CursorPage<ReportMessage> messages(@AuthenticationPrincipal Jwt jwt, @PathVariable long reportId,
                                       @RequestParam(required = false) Integer size,
                                       @RequestParam(required = false) String cursor) {
        return reports.messages(Long.parseLong(jwt.getSubject()), reportId, size, cursor);
    }

    @PostMapping("/admin/reports/{reportId}/resolve")
    AdminReportResponse resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable long reportId,
                                @RequestBody JsonNode body) {
        return reports.resolve(Long.parseLong(jwt.getSubject()), reportId, body);
    }
}
