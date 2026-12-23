package com.samgim.call;

import com.samgim.inbox.InboxItem;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/call-assignments")
class CallAssignmentController {
    private final AssignmentService assignments;

    CallAssignmentController(AssignmentService assignments) {
        this.assignments = assignments;
    }

    @PostMapping("/{assignmentId}/accept")
    InboxItem accept(@AuthenticationPrincipal Jwt jwt, @PathVariable long assignmentId) {
        return assignments.accept(Long.parseLong(jwt.getSubject()), assignmentId);
    }

    @PostMapping("/{assignmentId}/decline")
    InboxItem decline(@AuthenticationPrincipal Jwt jwt, @PathVariable long assignmentId) {
        return assignments.decline(Long.parseLong(jwt.getSubject()), assignmentId);
    }
}
