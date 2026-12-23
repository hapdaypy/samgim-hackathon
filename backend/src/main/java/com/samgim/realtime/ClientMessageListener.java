package com.samgim.realtime;

import tools.jackson.databind.JsonNode;

/** 인증된 연결이 보낸 메시지 중 {@link #type()}이 같은 것을 받는다. */
public interface ClientMessageListener {
    String type();

    void handle(long userId, JsonNode data);
}
