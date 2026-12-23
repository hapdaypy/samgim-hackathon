package com.samgim.chat;

import java.time.Duration;
import java.time.Instant;

import com.samgim.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 통합 테스트에서는 스케줄러가 먼저 만료할 수 있어, 스케줄러 없이 수락 조건을 확인한다. */
class FeedbackThreadExpiryTest {
    private static final Instant CREATED = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void cannotBeAcceptedFromTheSeventhDayEvenBeforeTheSweep() {
        Instant deadline = CREATED.plus(Duration.ofDays(7));

        assertThatThrownBy(() -> thread().accept(deadline))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo("INVALID_STATE"));
        thread().accept(deadline.minusMillis(1));
        assertThat(thread().expire(deadline.minusMillis(1))).isFalse();
        assertThat(thread().expire(deadline)).isTrue();
    }

    private static FeedbackThread thread() {
        return new FeedbackThread(1, 3, 3, CREATED);
    }
}
