package com.samgim.inbox;

import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InboxController {
    private final InboxReader inbox;

    InboxController(InboxReader inbox) {
        this.inbox = inbox;
    }

    @GetMapping("/trainers/me/requests")
    CursorPage<InboxItem> list(@AuthenticationPrincipal Jwt jwt,
                               @RequestParam(required = false) String status,
                               @RequestParam(required = false) Integer size,
                               @RequestParam(required = false) String cursor) {
        int limit = Cursors.resolveSize(size);
        var filter = parseStatus(status);
        var after = cursor == null ? null : InboxCursor.decode(cursor);
        var found = inbox.list(Long.parseLong(jwt.getSubject()), filter, after, limit + 1);
        if (found.size() <= limit) {
            return new CursorPage<>(found, null);
        }
        var page = found.subList(0, limit);
        var last = page.getLast();
        return new CursorPage<>(page, new InboxCursor(last.requestedAt(), last.kind(), last.id()).encode());
    }

    private static InboxStatus parseStatus(String status) {
        if (status == null) {
            return null;
        }
        try {
            return InboxStatus.valueOf(status);
        } catch (IllegalArgumentException exception) {
            throw InvalidInput.field("status", "올바른 상태를 입력해 주세요.");
        }
    }
}
