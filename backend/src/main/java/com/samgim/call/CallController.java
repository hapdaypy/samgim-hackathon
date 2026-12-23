package com.samgim.call;

import com.samgim.common.CursorPage;
import com.samgim.review.ReviewRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/calls")
class CallController {
    private final CallService calls;

    CallController(CallService calls) {
        this.calls = calls;
    }

    @GetMapping
    CursorPage<CallResponse> history(@AuthenticationPrincipal Jwt jwt,
                                     @RequestParam(required = false) Integer size,
                                     @RequestParam(required = false) String cursor) {
        return calls.history(userId(jwt), size, cursor);
    }

    @GetMapping("/{callId}")
    CallResponse detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long callId) {
        return calls.detail(userId(jwt), callId);
    }

    @PostMapping("/{callId}/end")
    CallResponse end(@AuthenticationPrincipal Jwt jwt, @PathVariable long callId) {
        return calls.end(userId(jwt), callId);
    }

    @GetMapping("/{callId}/ice-servers")
    IceServersResponse iceServers(@AuthenticationPrincipal Jwt jwt, @PathVariable long callId) {
        return calls.iceServers(userId(jwt), callId);
    }

    @PutMapping("/{callId}/review")
    CallResponse review(@AuthenticationPrincipal Jwt jwt, @PathVariable long callId,
                        @RequestBody ReviewRequest request) {
        return calls.review(userId(jwt), callId, request);
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
