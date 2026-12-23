package com.samgim.call;

import com.samgim.common.Role;
import com.samgim.realtime.ClientMessageListener;
import com.samgim.realtime.Connections;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class CallSignalListener implements ClientMessageListener {
    private final CallReader reader;
    private final Connections connections;

    CallSignalListener(CallReader reader, Connections connections) {
        this.reader = reader;
        this.connections = connections;
    }

    @Override
    public String type() {
        return "CALL_SIGNAL";
    }

    // 신호의 순서가 바뀌지 않게 받은 스레드에서 바로 보낸다.
    @Override
    public void handle(long userId, JsonNode data) {
        var callId = CallMessages.callId(data);
        var kind = kindOf(data);
        if (callId.isEmpty() || kind == null) {
            return;
        }
        reader.activeParticipants(callId.getAsLong()).ifPresent(participants -> {
            var role = participants.roleOf(userId);
            if (role != null && kind.isAllowedFor(role)) {
                connections.send(participants.peerOf(userId), "CALL_SIGNAL",
                        new Signal(callId.getAsLong(), kind, data.get("payload")));
            }
        });
    }

    private static Kind kindOf(JsonNode data) {
        JsonNode value = data.path("kind");
        if (value.isString()) {
            for (var kind : Kind.values()) {
                if (kind.name().equals(value.asString())) {
                    return kind;
                }
            }
        }
        return null;
    }

    private enum Kind {
        READY,
        OFFER,
        ANSWER,
        ICE;

        boolean isAllowedFor(Role role) {
            return switch (this) {
                case OFFER -> role == Role.MEMBER;
                case ANSWER -> role == Role.TRAINER;
                case READY, ICE -> true;
            };
        }
    }

    private record Signal(long callId, Kind kind, JsonNode payload) {}
}
