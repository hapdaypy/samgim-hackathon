package com.samgim.realtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.samgim.common.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

@Component
class RealtimeHandler extends TextWebSocketHandler implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(RealtimeHandler.class);
    private static final int MESSAGE_SIZE_LIMIT = 64 * 1024;
    private static final CloseStatus UNAUTHORIZED = new CloseStatus(4401);
    private static final String CONNECTION = "connection";

    private final Connections connections;
    private final JwtDecoder decoder;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;
    private final RealtimeProperties properties;
    private final Map<String, ClientMessageListener> listeners;
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("websocket-timer").factory());

    RealtimeHandler(Connections connections, JwtDecoder decoder, ObjectMapper mapper, ApplicationEventPublisher events,
                    RealtimeProperties properties, List<ClientMessageListener> listeners) {
        this.connections = connections;
        this.decoder = decoder;
        this.mapper = mapper;
        this.events = events;
        this.properties = properties;
        this.listeners = listeners.stream().collect(toMap(ClientMessageListener::type, identity()));
        long tick = Math.min(properties.pingInterval().toNanos(), TimeUnit.SECONDS.toNanos(1));
        timer.scheduleAtFixedRate(this::maintain, tick, tick, TimeUnit.NANOSECONDS);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(MESSAGE_SIZE_LIMIT);
        var connection = new Connection(session, this::closed);
        session.getAttributes().put(CONNECTION, connection);
        connection.start();
        timer.schedule(() -> connection.closeIfUnauthenticated(UNAUTHORIZED),
                properties.authTimeout().toNanos(), TimeUnit.NANOSECONDS);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        var connection = connectionOf(session);
        connection.received();
        if (connection.isClosed()) {
            return;
        }
        if (connection.userId() == null) {
            authenticate(connection, message.getPayload());
        } else {
            // 정지되거나 세션이 끝난 사용자의 메시지는 처리하지 않는다.
            if (stillAuthorized(connection)) {
                dispatch(connection.userId(), message.getPayload());
            }
        }
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) {
        connectionOf(session).received();
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        connectionOf(session).close(CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connectionOf(session).close(status);
    }

    @Override
    public void destroy() {
        timer.shutdownNow();
    }

    private void authenticate(Connection connection, String payload) {
        long userId;
        Instant expiresAt;
        String accessToken;
        UUID sessionId;
        try {
            JsonNode message = mapper.readTree(payload);
            JsonNode token = message.path("data").path("accessToken");
            if (!"AUTH".equals(typeOf(message)) || !token.isString()) {
                connection.close(UNAUTHORIZED);
                return;
            }
            accessToken = token.asString();
            var jwt = decoder.decode(accessToken);
            if (Role.ADMIN.name().equals(jwt.getClaimAsString("role"))) {
                connection.close(UNAUTHORIZED);
                return;
            }
            sessionId = UUID.fromString(jwt.getClaimAsString("sid"));
            userId = Long.parseLong(jwt.getSubject());
            expiresAt = jwt.getExpiresAt();
        } catch (RuntimeException exception) {
            connection.close(UNAUTHORIZED);
            return;
        }
        if (!connection.authenticate(userId, expiresAt, accessToken, sessionId)) {
            return;
        }
        // 목록에 넣기 전에 큐에 넣어야 READY가 항상 첫 메시지다.
        connection.enqueue(connections.message("READY", Map.of()));
        if (connections.add(connection)) {
            events.publishEvent(new PresenceChanged(userId, true));
        }
        // 확인한 뒤 목록에 넣기 전에 세션이 지워졌으면 끊을 대상을 못 찾았으므로 다시 확인한다.
        stillAuthorized(connection);
    }

    @TransactionalEventListener(fallbackExecution = true)
    void sessionsEnded(SessionsEnded ended) {
        for (var connection : connections.all()) {
            if (ended.sessionIds().contains(connection.sessionId())) {
                connection.close(UNAUTHORIZED);
            }
        }
    }

    /** 아니면 4401로 끊는다. */
    private boolean stillAuthorized(Connection connection) {
        try {
            decoder.decode(connection.token());
            return true;
        } catch (RuntimeException exception) {
            connection.close(UNAUTHORIZED);
            return false;
        }
    }

    private void dispatch(long userId, String payload) {
        String type = null;
        try {
            JsonNode message = mapper.readTree(payload);
            type = typeOf(message);
            var listener = type == null ? null : listeners.get(type);
            if (listener != null) {
                listener.handle(userId, message.path("data"));
            }
        } catch (RuntimeException exception) {
            // 예외 문구에 본문이 섞일 수 있어 종류만 남긴다.
            log.warn("받은 메시지를 버립니다: type={}, {}", listeners.containsKey(type) ? type : null,
                    exception.getClass().getName());
        }
    }

    private void closed(Connection connection) {
        if (connection.userId() != null && connections.remove(connection)) {
            events.publishEvent(new PresenceChanged(connection.userId(), false));
        }
    }

    private void maintain() {
        long now = System.nanoTime();
        var time = Instant.now();
        for (var connection : connections.all()) {
            try {
                if (connection.silentNanos(now) >= properties.pongTimeout().toNanos()) {
                    connection.close(CloseStatus.SESSION_NOT_RELIABLE);
                } else if (connection.tokenExpired(time)) {
                    connection.close(UNAUTHORIZED);
                } else {
                    connection.pingIfDue(now, properties.pingInterval().toNanos());
                }
            } catch (RuntimeException exception) {
                // 예외가 밖으로 나가면 이후의 주기 작업이 모두 멈춘다.
                log.warn("연결을 관리하지 못했습니다.", exception);
            }
        }
    }

    private static String typeOf(JsonNode message) {
        JsonNode type = message.path("type");
        return type.isString() ? type.asString() : null;
    }

    private static Connection connectionOf(WebSocketSession session) {
        return (Connection) session.getAttributes().get(CONNECTION);
    }
}
