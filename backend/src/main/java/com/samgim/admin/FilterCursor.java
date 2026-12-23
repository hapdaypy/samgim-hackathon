package com.samgim.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

import com.samgim.common.Cursors;
import com.samgim.common.IdCursor;
import com.samgim.common.InvalidInput;
import com.samgim.common.TimeIdCursor;

/**
 * 거른 조건까지 묶은 커서. 검색어가 커서를 타고 접근 로그에 남지 않게 조건은 해시로 넣는다.
 */
final class FilterCursor {
    private final String filters;

    private FilterCursor(String filters) {
        this.filters = filters;
    }

    static FilterCursor of(Object... filters) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(Arrays.toString(filters).getBytes(StandardCharsets.UTF_8));
            return new FilterCursor(HexFormat.of().formatHex(hash, 0, 8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    String encode(TimeIdCursor position) {
        return Cursors.encode(filters + "|" + position.encode());
    }

    String encode(long id) {
        return Cursors.encode(filters + "|" + IdCursor.encode(id));
    }

    TimeIdCursor decodeTime(String cursor) {
        return cursor == null ? null : TimeIdCursor.decode(position(cursor));
    }

    Long decodeId(String cursor) {
        return cursor == null ? null : IdCursor.decode(position(cursor));
    }

    private String position(String cursor) {
        String value = Cursors.decode(cursor);
        if (!value.startsWith(filters + "|")) {
            throw InvalidInput.field("cursor", "커서 형식이 올바르지 않습니다.");
        }
        return value.substring(filters.length() + 1);
    }
}
