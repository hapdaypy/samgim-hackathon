package com.samgim.call;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/** 통화별로 CALL_CONNECTED를 보낸 사용자. 메모리에만 있어 서버를 다시 시작하면 시간 초과 규칙으로 정리된다. */
@Component
class ConnectedParticipants {
    private final Map<Long, Set<Long>> users = new ConcurrentHashMap<>();

    /** 지금까지 보낸 사람 수를 돌려준다. */
    int add(long callId, long userId) {
        var connected = users.computeIfAbsent(callId, id -> ConcurrentHashMap.newKeySet());
        connected.add(userId);
        return connected.size();
    }

    void remove(long callId) {
        users.remove(callId);
    }
}
