package com.samgim.call;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.samgim.common.Role;
import com.samgim.common.Texts;
import com.samgim.realtime.ClientMessageListener;
import com.samgim.realtime.Connections;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 통화 중 채팅은 전달만 하고 저장하거나 로그에 남기지 않는다. */
@Component
class CallChatListener implements ClientMessageListener {
    private static final int MAX_LENGTH = 500;

    private final CallReader reader;
    private final Connections connections;

    CallChatListener(CallReader reader, Connections connections) {
        this.reader = reader;
        this.connections = connections;
    }

    @Override
    public String type() {
        return "CALL_CHAT";
    }

    @Override
    public void handle(long userId, JsonNode data) {
        var callId = CallMessages.callId(data);
        JsonNode text = data.path("text");
        if (callId.isEmpty() || !text.isString() || text.asString().isBlank()
                || Texts.length(text.asString()) > MAX_LENGTH) {
            return;
        }
        reader.activeParticipants(callId.getAsLong()).ifPresent(participants -> {
            var role = participants.roleOf(userId);
            if (role == null) {
                return;
            }
            var chat = new Chat(callId.getAsLong(), text.asString(), role,
                    Instant.now().truncatedTo(ChronoUnit.MICROS));
            connections.send(participants.memberId(), "CALL_CHAT", chat);
            connections.send(participants.trainerId(), "CALL_CHAT", chat);
        });
    }

    private record Chat(long callId, String text, Role senderRole, Instant sentAt) {}
}
