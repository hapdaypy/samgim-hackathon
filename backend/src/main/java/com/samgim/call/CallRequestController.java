package com.samgim.call;

import com.samgim.common.CursorPage;
import com.samgim.inbox.InboxItem;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/call-requests")
class CallRequestController {
    private final CallRequestService requests;

    CallRequestController(CallRequestService requests) {
        this.requests = requests;
    }

    @PostMapping
    ResponseEntity<CallRequestResponse> create(@AuthenticationPrincipal Jwt jwt,
                                               @RequestBody CreateCallRequest request) {
        var result = requests.create(userId(jwt), request.validated());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.response());
    }

    @GetMapping
    CursorPage<CallRequestResponse> list(@AuthenticationPrincipal Jwt jwt,
                                         @RequestParam(required = false) String status,
                                         @RequestParam(required = false) Integer size,
                                         @RequestParam(required = false) String cursor) {
        return requests.list(userId(jwt), status, size, cursor);
    }

    @GetMapping("/{requestId}")
    CallRequestResponse detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long requestId) {
        return requests.detail(userId(jwt), requestId);
    }

    @PostMapping("/{requestId}/cancel")
    CallRequestResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable long requestId) {
        return requests.cancel(userId(jwt), requestId);
    }

    @PostMapping("/{requestId}/accept")
    CallRequestResponse accept(@AuthenticationPrincipal Jwt jwt, @PathVariable long requestId) {
        return requests.accept(userId(jwt), requestId);
    }

    @PostMapping("/{requestId}/ready")
    InboxItem ready(@AuthenticationPrincipal Jwt jwt, @PathVariable long requestId) {
        return requests.ready(userId(jwt), requestId);
    }

    @PostMapping("/{requestId}/decline")
    InboxItem decline(@AuthenticationPrincipal Jwt jwt, @PathVariable long requestId) {
        return requests.decline(userId(jwt), requestId);
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
