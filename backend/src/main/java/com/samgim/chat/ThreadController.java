package com.samgim.chat;

import com.samgim.common.CursorPage;
import com.samgim.common.Role;
import com.samgim.review.ReviewRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
@RequestMapping("/feedback-threads")
class ThreadController {
    private final ThreadService threads;

    ThreadController(ThreadService threads) {
        this.threads = threads;
    }

    @PostMapping
    ResponseEntity<SentMessageResponse> create(@AuthenticationPrincipal Jwt jwt,
                                               @RequestBody CreateThreadRequest request) {
        return respond(threads.create(userId(jwt), request));
    }

    @GetMapping
    CursorPage<ThreadResponse> list(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(required = false) String state,
                                    @RequestParam(required = false) Integer size,
                                    @RequestParam(required = false) String cursor) {
        return threads.list(userId(jwt), Role.valueOf(jwt.getClaimAsString("role")), state, size, cursor);
    }

    @GetMapping("/{threadId}")
    ThreadResponse detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.detail(userId(jwt), threadId);
    }

    @GetMapping("/{threadId}/messages")
    CursorPage<MessageResponse> messages(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId,
                                         @RequestParam(required = false) Integer size,
                                         @RequestParam(required = false) String cursor) {
        return threads.messages(userId(jwt), threadId, size, cursor);
    }

    @PostMapping("/{threadId}/messages")
    ResponseEntity<SentMessageResponse> send(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId,
                                             @RequestBody SendMessageRequest request) {
        return respond(threads.send(userId(jwt), threadId, request));
    }

    @PostMapping("/{threadId}/accept")
    ThreadResponse accept(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.accept(userId(jwt), threadId);
    }

    @PostMapping("/{threadId}/decline")
    ThreadResponse decline(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.decline(userId(jwt), threadId);
    }

    @PostMapping("/{threadId}/cancel")
    ThreadResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.cancel(userId(jwt), threadId);
    }

    @PostMapping("/{threadId}/close-request")
    ThreadResponse requestClose(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.requestClose(userId(jwt), threadId);
    }

    @PostMapping("/{threadId}/close-request/accept")
    ThreadResponse agreeToClose(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.agreeToClose(userId(jwt), threadId);
    }

    @PostMapping("/{threadId}/close-request/decline")
    ThreadResponse declineToClose(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.declineToClose(userId(jwt), threadId);
    }

    @PostMapping("/{threadId}/close")
    ThreadResponse end(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId) {
        return threads.end(userId(jwt), threadId);
    }

    @PutMapping("/{threadId}/review")
    ThreadResponse review(@AuthenticationPrincipal Jwt jwt, @PathVariable long threadId,
                          @RequestBody ReviewRequest request) {
        return threads.review(userId(jwt), threadId, request);
    }

    private static ResponseEntity<SentMessageResponse> respond(ThreadService.Sent sent) {
        return ResponseEntity.status(sent.created() ? HttpStatus.CREATED : HttpStatus.OK).body(sent.response());
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
