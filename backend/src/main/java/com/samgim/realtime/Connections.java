package com.samgim.realtime;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import tools.jackson.databind.ObjectMapper;

/** 사용자별 인증된 연결. 접속 정보는 이 서버의 메모리에만 있다. */
@Component
public class Connections {
    private final ConcurrentHashMap<Long, Set<Connection>> connections = new ConcurrentHashMap<>();
    private final Map<Long, Instant> disconnectedAt = new ConcurrentHashMap<>();
    private final Instant startedAt = now();
    private final ObjectMapper mapper;

    Connections(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public boolean isOnline(long userId) {
        return connections.containsKey(userId);
    }

    public Set<Long> onlineUserIds() {
        return Set.copyOf(connections.keySet());
    }

    /** 접속 중이면 비어 있다. 이 서버에 접속한 적이 없으면 서버가 시작한 시각이다. */
    public Optional<Instant> offlineSince(long userId) {
        if (isOnline(userId)) {
            return Optional.empty();
        }
        return Optional.of(disconnectedAt.getOrDefault(userId, startedAt));
    }

    public void send(long userId, String type, Object data) {
        var targets = connections.get(userId);
        if (targets != null) {
            var message = message(type, data);
            targets.forEach(connection -> connection.enqueue(message));
        }
    }

    public void broadcast(String type, Object data) {
        var message = message(type, data);
        all().forEach(connection -> connection.enqueue(message));
    }

    Collection<Connection> all() {
        return connections.values().stream().flatMap(Set::stream).toList();
    }

    /** 그 사용자의 첫 연결이면 true. */
    boolean add(Connection connection) {
        var first = new AtomicBoolean();
        connections.compute(connection.userId(), (userId, set) -> {
            // 닫기와 겹쳐도 닫힌 연결이 목록에 남지 않게 잠근 안에서 확인한다.
            if (connection.isClosed()) {
                return set;
            }
            if (set == null) {
                first.set(true);
                set = ConcurrentHashMap.newKeySet();
            }
            set.add(connection);
            return set;
        });
        return first.get();
    }

    /** 그 사용자의 마지막 연결을 없앴으면 true. 같은 연결을 두 번 없애도 한 번만 true다. */
    boolean remove(Connection connection) {
        var last = new AtomicBoolean();
        connections.computeIfPresent(connection.userId(), (userId, set) -> {
            if (!set.remove(connection) || !set.isEmpty()) {
                return set;
            }
            disconnectedAt.put(userId, now());
            last.set(true);
            return null;
        });
        return last.get();
    }

    TextMessage message(String type, Object data) {
        return new TextMessage(mapper.writeValueAsString(new Envelope(type, data)));
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private record Envelope(String type, Object data) {}
}
