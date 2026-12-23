package com.samgim.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.samgim.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginAttemptsTest {
    private final MutableClock clock = new MutableClock();
    private final LoginAttempts attempts = new LoginAttempts(clock);

    @Test
    void sameEmailAndIpIsBlockedAfterTenFailures() {
        fail(9, "a@example.com", "1.1.1.1");
        allowed("a@example.com", "1.1.1.1");
        attempts.fail("A@example.com ", "1.1.1.1");
        blocked("a@example.com", "1.1.1.1");
        allowed("a@example.com", "2.2.2.2");
        allowed("b@example.com", "1.1.1.1");
    }

    @Test
    void emailAndIpHaveTheirOwnLimits() {
        for (int ip = 0; ip < 30; ip++) {
            attempts.fail("a@example.com", "10.0.0." + ip);
        }
        blocked("a@example.com", "10.0.1.1");
        allowed("b@example.com", "10.0.1.1");

        for (int email = 0; email < 50; email++) {
            attempts.fail("user" + email + "@example.com", "9.9.9.9");
        }
        blocked("new@example.com", "9.9.9.9");
        allowed("new@example.com", "8.8.8.8");
    }

    @Test
    void windowStartsAtTheFirstFailureAndIsNotExtended() {
        fail(1, "a@example.com", "1.1.1.1");
        clock.advance(Duration.ofMinutes(14));
        fail(9, "a@example.com", "1.1.1.1");
        assertThatThrownBy(() -> attempts.fail("a@example.com", "1.1.1.1")).isInstanceOf(ApiException.class);
        clock.advance(Duration.ofSeconds(59));
        blocked("a@example.com", "1.1.1.1");
        clock.advance(Duration.ofSeconds(1));
        allowed("a@example.com", "1.1.1.1");
    }

    @Test
    void purgeRemovesOnlyExpiredRecords() {
        fail(1, "a@example.com", "1.1.1.1");
        clock.advance(Duration.ofMinutes(10));
        fail(1, "b@example.com", "2.2.2.2");
        assertThat(attempts.size()).isEqualTo(6);
        clock.advance(Duration.ofMinutes(5));
        attempts.purge();
        assertThat(attempts.size()).isEqualTo(3);
    }

    private void fail(int times, String email, String ip) {
        for (int i = 0; i < times; i++) {
            attempts.fail(email, ip);
        }
    }

    private void allowed(String email, String ip) {
        assertThatCode(() -> attempts.check(email, ip)).doesNotThrowAnyException();
    }

    private void blocked(String email, String ip) {
        assertThatThrownBy(() -> attempts.check(email, ip)).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.getCode()).isEqualTo("TOO_MANY_REQUESTS"));
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-24T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
