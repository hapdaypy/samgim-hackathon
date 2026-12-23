package com.samgim.common;

import java.time.DateTimeException;
import java.time.Instant;

public record TimeIdCursor(Instant time, long id) {
    private static final Instant EARLIEST = Instant.parse("0000-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("+10000-01-01T00:00:00Z");

    public String encode() {
        return Cursors.encode(sortValue());
    }

    public static TimeIdCursor decode(String cursor) {
        String value = Cursors.decode(cursor);
        String[] parts = value.split(",", -1);
        if (parts.length == 2) {
            try {
                var position = new TimeIdCursor(Instant.parse(parts[0]), Long.parseLong(parts[1]));
                if (position.id > 0 && position.sortValue().equals(value)
                        && position.time.getNano() % 1000 == 0
                        && !position.time.isBefore(EARLIEST)
                        && position.time.isBefore(LATEST)) {
                    return position;
                }
            } catch (DateTimeException | NumberFormatException exception) {
                throw invalidCursor();
            }
        }
        throw invalidCursor();
    }

    private String sortValue() {
        return time + "," + id;
    }

    private static ApiException invalidCursor() {
        return InvalidInput.field("cursor", "커서 형식이 올바르지 않습니다.");
    }
}
