package com.samgim;

import com.samgim.common.ApiException;
import com.samgim.common.Cursors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CursorsTest {
    @Test
    void cursorRoundTripsWithUrlSafeEncoding() {
        String value = "운동/2026-12-23T05:00:00Z/42";
        String cursor = Cursors.encode(value);
        assertThat(cursor).matches("[A-Za-z0-9_-]+");
        assertThat(Cursors.decode(cursor)).isEqualTo(value);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"!", "_w", "YQ=", "YR"})
    void rejectsInvalidCursors(String cursor) {
        assertThatThrownBy(() -> Cursors.decode(cursor))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getStatus().value()).isEqualTo(400);
                    assertThat(error.getCode()).isEqualTo("INVALID_INPUT");
                });
    }

    @Test
    void resolvesDefaultAndAcceptsBounds() {
        assertThat(Cursors.resolveSize(null)).isEqualTo(20);
        assertThat(Cursors.resolveSize(1)).isEqualTo(1);
        assertThat(Cursors.resolveSize(50)).isEqualTo(50);
    }
}
