package com.samgim.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 테스트용 WebSocket 클라이언트. 받은 메시지를 모아 두고 종류와 조건으로 꺼낸다. */
public final class RealtimeClient implements AutoCloseable {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private final ObjectMapper mapper;
    private final List<JsonNode> messages = new ArrayList<>();
    private final CompletableFuture<Integer> closeCode = new CompletableFuture<>();
    private WebSocket socket;

    private RealtimeClient(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    static RealtimeClient open(URI uri, String origin, ObjectMapper mapper) {
        var client = new RealtimeClient(mapper);
        client.socket = HTTP.newWebSocketBuilder()
                .header("Origin", origin)
                .buildAsync(uri, client.new Receiver())
                .orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                .join();
        return client;
    }

    public void send(String text) {
        socket.sendText(text, true).orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).join();
    }

    public void send(String type, Object data) {
        send(mapper.writeValueAsString(mapper.createObjectNode()
                .put("type", type)
                .set("data", mapper.valueToTree(data))));
    }

    public JsonNode await(String type) {
        return await(type, data -> true);
    }

    /** 종류와 조건이 맞는 가장 먼저 받은 메시지를 꺼내 그 data를 돌려준다. */
    public synchronized JsonNode await(String type, Predicate<JsonNode> condition) {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (true) {
            for (var iterator = messages.iterator(); iterator.hasNext(); ) {
                var message = iterator.next();
                if (type.equals(message.get("type").asString()) && condition.test(message.get("data"))) {
                    iterator.remove();
                    return message.get("data");
                }
            }
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining <= 0) {
                throw new AssertionError(type + " 메시지를 받지 못했습니다. 남은 메시지: " + messages);
            }
            try {
                wait(remaining);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        }
    }

    /** 받았지만 아직 꺼내지 않은 그 종류의 data. */
    public synchronized List<JsonNode> pending(String type) {
        return messages.stream()
                .filter(message -> type.equals(message.get("type").asString()))
                .map(message -> message.get("data"))
                .toList();
    }

    public int awaitClose() {
        return closeCode.orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).join();
    }

    @Override
    public void close() {
        if (!socket.isOutputClosed()) {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "")
                    .orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                    .exceptionally(exception -> null)
                    .join();
        }
    }

    private synchronized void add(JsonNode message) {
        messages.add(message);
        notifyAll();
    }

    private final class Receiver implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                add(mapper.readTree(text.toString()));
                text.setLength(0);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            closeCode.complete(statusCode);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            closeCode.completeExceptionally(error);
        }
    }
}
