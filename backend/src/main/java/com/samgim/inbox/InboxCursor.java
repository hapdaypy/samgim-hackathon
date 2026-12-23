package com.samgim.inbox;

import java.time.DateTimeException;
import java.time.Instant;

import com.samgim.common.ApiException;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;

record InboxCursor(Instant requestedAt, InboxKind kind, long id) {
    private static final Instant EARLIEST = Instant.parse("0000-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("+10000-01-01T00:00:00Z");

    String encode() {
        return Cursors.encode(sortValue());
    }

    static InboxCursor decode(String cursor) {
        String value = Cursors.decode(cursor);
        String[] parts = value.split(",", -1);
        if (parts.length == 3) {
            try {
                var position = new InboxCursor(
                        Instant.parse(parts[0]), InboxKind.valueOf(parts[1]), Long.parseLong(parts[2]));
                if (position.id > 0 && position.sortValue().equals(value)
                        && position.requestedAt.getNano() % 1000 == 0
                        && !position.requestedAt.isBefore(EARLIEST)
                        && position.requestedAt.isBefore(LATEST)) {
                    return position;
                }
            } catch (DateTimeException | IllegalArgumentException exception) {
                throw invalidCursor();
            }
        }
        throw invalidCursor();
    }

    private String sortValue() {
        return requestedAt + "," + kind + "," + id;
    }

    private static ApiException invalidCursor() {
        return InvalidInput.field("cursor", "커서 형식이 올바르지 않습니다.");
    }
}
