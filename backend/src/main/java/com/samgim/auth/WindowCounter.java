package com.samgim.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** 첫 기록부터 일정 시간이 지나면 0으로 돌아가는 횟수. 스레드 안전하지 않으므로 부르는 쪽에서 잠근다. */
final class WindowCounter {
    private final Map<String, Window> windows = new HashMap<>();

    int count(String key, Instant now) {
        var window = windows.get(key);
        return window == null || !window.endsAt().isAfter(now) ? 0 : window.count();
    }

    void add(String key, Instant now, Duration length) {
        windows.compute(key, (ignored, window) -> window == null || !window.endsAt().isAfter(now)
                ? new Window(1, now.plus(length))
                : new Window(window.count() + 1, window.endsAt()));
    }

    void purge(Instant now) {
        windows.values().removeIf(window -> !window.endsAt().isAfter(now));
    }

    int size() {
        return windows.size();
    }

    private record Window(int count, Instant endsAt) {}
}
