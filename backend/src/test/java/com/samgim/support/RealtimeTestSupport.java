package com.samgim.support;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.samgim.common.Role;
import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 실제 포트로 띄워 WebSocket까지 확인한다. 시간 제한은 테스트가 기다릴 수 있게 줄인다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.realtime.auth-timeout=2s",
        "app.realtime.ping-interval=500ms",
        "app.realtime.pong-timeout=4s"
})
public abstract class RealtimeTestSupport extends ApiTestSupport {
    protected static final String ORIGIN = "http://localhost:3000";

    @Value("${local.server.port}") protected int port;
    @Autowired protected Connections connections;
    @Autowired protected EventExecutor executor;

    private final List<RealtimeClient> clients = new ArrayList<>();

    @AfterEach
    void closeClients() {
        clients.forEach(RealtimeClient::close);
        clients.clear();
        await().atMost(Duration.ofSeconds(10)).until(() -> connections.onlineUserIds().isEmpty());
    }

    protected RealtimeClient open() {
        return open(ORIGIN);
    }

    protected RealtimeClient open(String origin) {
        var client = RealtimeClient.open(URI.create("ws://localhost:" + port + PREFIX + "/ws"), origin, mapper);
        clients.add(client);
        return client;
    }

    /** 인증을 마친 연결. */
    protected RealtimeClient connect(String email) {
        var client = open();
        client.send("AUTH", Map.of("accessToken", accessToken(email)));
        client.await("READY");
        return client;
    }

    protected String accessToken(String email) {
        Role role = Role.valueOf(jdbc.queryForObject("SELECT role FROM users WHERE email = ?", String.class, email));
        return tokens.issue(userId(email), role).accessToken();
    }

    /** 지금까지 넘긴 이벤트를 모두 처리해도 그 종류의 메시지가 더 오지 않았는지 확인한다. */
    protected void assertNothingSent(RealtimeClient client, String email, String type) {
        String mark = UUID.randomUUID().toString();
        long userId = userId(email);
        executor.execute(() -> connections.send(userId, "TEST_MARK", Map.of("mark", mark)));
        client.await("TEST_MARK", data -> mark.equals(data.get("mark").asString()));
        assertThat(client.pending(type)).isEmpty();
    }
}
