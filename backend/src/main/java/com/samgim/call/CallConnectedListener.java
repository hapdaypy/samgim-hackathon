package com.samgim.call;

import com.samgim.realtime.ClientMessageListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class CallConnectedListener implements ClientMessageListener {
    private final CallService calls;

    CallConnectedListener(CallService calls) {
        this.calls = calls;
    }

    @Override
    public String type() {
        return "CALL_CONNECTED";
    }

    @Override
    public void handle(long userId, JsonNode data) {
        CallMessages.callId(data).ifPresent(callId -> calls.connected(userId, callId));
    }
}
