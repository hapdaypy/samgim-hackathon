package com.samgim.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import com.samgim.common.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 비밀번호 실패 횟수 제한. 로그인, 카카오 연결, 탈퇴, 관리자 로그인이 함께 센다. 서버 메모리에서 세므로
 * 서버를 여러 대로 늘리면 공용 저장소로 옮겨야 한다.
 *
 * <p>쓰는 순서: 비밀번호를 비교하기 전에 {@link #check}, 틀리면 {@link #fail}, 맞으면 다시 {@link #check}.
 * 그래야 동시에 보낸 요청으로 제한보다 많이 시도하지 못한다.
 */
@Component
public class LoginAttempts {
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int PAIR_LIMIT = 10;
    private static final int EMAIL_LIMIT = 30;
    private static final int IP_LIMIT = 50;

    private final Clock clock;
    private final WindowCounter counter = new WindowCounter();

    @Autowired
    LoginAttempts() {
        this(Clock.systemUTC());
    }

    LoginAttempts(Clock clock) {
        this.clock = clock;
    }

    /** 막혔으면 429 TOO_MANY_REQUESTS. */
    public synchronized void check(String email, String ip) {
        Instant now = clock.instant();
        if (limits(email, ip).stream().anyMatch(limit -> counter.count(limit.key(), now) >= limit.max())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS",
                    "로그인을 너무 많이 시도했어요. 잠시 뒤 다시 시도해 주세요.");
        }
    }

    /**
     * 실패를 센다. 그 사이 다른 요청이 제한을 채웠으면 세지 않고 429를 던지므로, 401을 돌려주기 전에 부른다.
     */
    public synchronized void fail(String email, String ip) {
        check(email, ip);
        Instant now = clock.instant();
        limits(email, ip).forEach(limit -> counter.add(limit.key(), now, WINDOW));
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    synchronized void purge() {
        counter.purge(clock.instant());
    }

    synchronized int size() {
        return counter.size();
    }

    private static List<Limit> limits(String email, String ip) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        return List.of(
                new Limit("pair:" + ip + " " + normalized, PAIR_LIMIT),
                new Limit("email:" + normalized, EMAIL_LIMIT),
                new Limit("ip:" + ip, IP_LIMIT));
    }

    private record Limit(String key, int max) {}
}
