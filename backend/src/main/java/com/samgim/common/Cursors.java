package com.samgim.common;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.springframework.http.HttpStatus;

public final class Cursors {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 50;

    private Cursors() {}

    public static int resolveSize(Integer size) {
        if (size == null) {
            return DEFAULT_SIZE;
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "size는 1 이상 50 이하여야 합니다.");
        }
        return size;
    }

    public static String encode(String sortValue) {
        if (sortValue == null || sortValue.isEmpty()) {
            throw new IllegalArgumentException("커서 정렬 기준값이 비어 있습니다.");
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sortValue.getBytes(StandardCharsets.UTF_8));
    }

    public static String decode(String cursor) {
        if (cursor != null && !cursor.isEmpty()) {
            try {
                byte[] bytes = Base64.getUrlDecoder().decode(cursor);
                String value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                if (encode(value).equals(cursor)) {
                    return value;
                }
            } catch (IllegalArgumentException | CharacterCodingException exception) {
                throw invalidCursor();
            }
        }
        throw invalidCursor();
    }

    private static ApiException invalidCursor() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "커서 형식이 올바르지 않습니다.");
    }
}
