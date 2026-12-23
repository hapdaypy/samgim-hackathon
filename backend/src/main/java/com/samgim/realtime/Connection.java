package com.samgim.realtime;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * 세션 하나. 보내기와 닫기는 전용 가상 스레드만 한다. 느린 연결이 부르는 쪽을 막지 않고,
 * 한 세션에 두 스레드가 동시에 쓰지 않는다.
 */
class Connection {
    private static final Logger log = LoggerFactory.getLogger(Connection.class);
    private static final int QUEUE_CAPACITY = 1000;

    private final WebSocketSession session;
    private final Consumer<Connection> onClose;
    private final BlockingQueue<WebSocketMessage<?>> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private volatile CloseStatus closeStatus;
    private volatile Long userId;
    private volatile Instant tokenExpiresAt;
    private volatile String token;
    private volatile UUID sessionId;
    private volatile long lastReceivedNanos = System.nanoTime();
    private long lastPingNanos = System.nanoTime();

    Connection(WebSocketSession session, Consumer<Connection> onClose) {
        this.session = session;
        this.onClose = onClose;
    }

    void start() {
        Thread.ofVirtual().name("websocket-" + session.getId()).start(this::write);
    }

    synchronized boolean authenticate(long userId, Instant tokenExpiresAt, String token, UUID sessionId) {
        if (isClosed()) {
            return false;
        }
        this.tokenExpiresAt = tokenExpiresAt;
        this.token = token;
        this.sessionId = sessionId;
        this.userId = userId;
        return true;
    }

    synchronized void closeIfUnauthenticated(CloseStatus status) {
        if (userId == null) {
            close(status);
        }
    }

    Long userId() {
        return userId;
    }

    String token() {
        return token;
    }

    UUID sessionId() {
        return sessionId;
    }

    boolean isClosed() {
        return closeStatus != null;
    }

    void received() {
        lastReceivedNanos = System.nanoTime();
    }

    long silentNanos(long now) {
        return now - lastReceivedNanos;
    }

    boolean tokenExpired(Instant now) {
        return !now.isBefore(tokenExpiresAt);
    }

    /** 관리 스레드만 부른다. */
    void pingIfDue(long now, long intervalNanos) {
        if (now - lastPingNanos >= intervalNanos) {
            lastPingNanos = now;
            enqueue(new PingMessage());
        }
    }

    void enqueue(WebSocketMessage<?> message) {
        if (!isClosed() && !queue.offer(message)) {
            close(CloseStatus.SESSION_NOT_RELIABLE);
        }
    }

    void close(CloseStatus status) {
        synchronized (this) {
            if (isClosed()) {
                return;
            }
            closeStatus = status;
            // 기다리는 스레드를 깨우기만 하면 되므로 내용은 보내지 않는다.
            queue.clear();
            queue.offer(new PingMessage());
        }
        onClose.accept(this);
    }

    private void write() {
        try {
            while (true) {
                var message = queue.take();
                if (isClosed()) {
                    break;
                }
                session.sendMessage(message);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            close(CloseStatus.SERVER_ERROR);
        } catch (IOException | RuntimeException exception) {
            log.debug("보내지 못해 연결을 끊습니다: {}", session.getId(), exception);
            close(CloseStatus.SERVER_ERROR);
        }
        closeSession();
    }

    private void closeSession() {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.close(closeStatus);
        } catch (IOException | RuntimeException exception) {
            log.debug("연결을 닫지 못했습니다: {}", session.getId(), exception);
        }
    }
}
