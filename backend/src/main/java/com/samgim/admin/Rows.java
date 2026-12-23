package com.samgim.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Function;

import com.samgim.common.CursorPage;

final class Rows {
    private Rows() {}

    static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** found는 limit보다 하나 더 읽은 것이다. */
    static <T> CursorPage<T> page(List<T> found, int limit, Function<T, String> cursorOf) {
        if (found.size() <= limit) {
            return new CursorPage<>(found, null);
        }
        var items = found.subList(0, limit);
        return new CursorPage<>(items, cursorOf.apply(items.getLast()));
    }
}
