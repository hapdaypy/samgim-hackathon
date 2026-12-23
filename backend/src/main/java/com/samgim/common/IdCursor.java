package com.samgim.common;

import org.springframework.http.HttpStatus;

public final class IdCursor {
    private IdCursor() {}

    public static String encode(long id) {
        return Cursors.encode(Long.toString(id));
    }

    public static long decode(String cursor) {
        String value = Cursors.decode(cursor);
        try {
            long id = Long.parseLong(value);
            if (id > 0 && Long.toString(id).equals(value)) {
                return id;
            }
        } catch (NumberFormatException exception) {
            throw invalidCursor();
        }
        throw invalidCursor();
    }

    private static ApiException invalidCursor() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "커서 형식이 올바르지 않습니다.");
    }
}
