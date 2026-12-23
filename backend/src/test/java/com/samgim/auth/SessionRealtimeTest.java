package com.samgim.auth;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import com.samgim.realtime.ClientMessageListener;
import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SessionRealtimeTest extends RealtimeTestSupport {
    @Autowired JwtDecoder decoder;
    @Autowired Probe probe;
    @MockitoSpyBean SessionTokenValidator validator;

    @Test
    void authRejectsEndedSessionsChangedRolesAndSuspendedUsers() {
        String member = createMember();
        var ended = openSession(member);
        transaction().executeWithoutResult(tx -> sessions.delete(sessionId(ended.accessToken())));
        assertRejected(ended.accessToken());

        String token = accessToken(member);
        jdbc.update("UPDATE users SET role = 'TRAINER' WHERE email = ?", member);
        assertRejected(token);
        jdbc.update("UPDATE users SET role = 'MEMBER' WHERE email = ?", member);
        suspend(member, null);
        assertRejected(token);
    }

    @Test
    void adminsCannotConnect() {
        assertRejected(accessToken(createAdmin()));
    }

    @Test
    void endingASessionClosesOnlyItsConnectionsAfterCommit() throws Exception {
        String member = createMember();
        var device = openSession(member);
        var first = connectWith(device.accessToken());
        var second = connect(member);
        var third = connect(member);

        perform(json(post(PREFIX + "/auth/logout"),
                mapper.writeValueAsString(Map.of("refreshToken", device.refreshToken()))))
                .andExpect(status().isNoContent());
        assertThat(first.awaitClose()).isEqualTo(4401);
        connections.send(userId(member), "HELLO", Map.of());
        second.await("HELLO");
        third.await("HELLO");

        transaction().executeWithoutResult(tx -> sessions.deleteAll(userId(member)));
        assertThat(second.awaitClose()).isEqualTo(4401);
        assertThat(third.awaitClose()).isEqualTo(4401);
        await().atMost(Duration.ofSeconds(10)).until(() -> !connections.isOnline(userId(member)));
    }

    @Test
    void rolledBackSessionDeletionKeepsTheConnection() {
        String member = createMember();
        var client = connect(member);
        transaction().executeWithoutResult(tx -> {
            sessions.deleteAll(userId(member));
            tx.setRollbackOnly();
        });
        connections.send(userId(member), "HELLO", Map.of());
        client.await("HELLO");
        assertThat(connections.isOnline(userId(member))).isTrue();
    }

    @Test
    void sessionDeletedBetweenTheCheckAndRegistrationLeavesNoConnection() {
        String member = createMember();
        String token = accessToken(member);
        var deleted = new AtomicBoolean();
        // 첫 확인이 통과한 직후, 이벤트 없이 지워 다시 확인하는 것만으로 끊기는지 본다.
        doAnswer(invocation -> {
            var result = invocation.callRealMethod();
            if (deleted.compareAndSet(false, true)) {
                jdbc.update("DELETE FROM auth_sessions WHERE user_id = ?", userId(member));
            }
            return result;
        }).when(validator).validate(any(Jwt.class));

        var client = open();
        client.send("AUTH", Map.of("accessToken", token));
        assertThat(client.awaitClose()).isEqualTo(4401);
        await().atMost(Duration.ofSeconds(10)).until(() -> !connections.isOnline(userId(member)));
    }

    @Test
    void connectionMadeWhileDeletionIsUncommittedIsClosedOnCommit() {
        String member = createMember();
        String token = accessToken(member);
        var client = open();
        transaction().executeWithoutResult(tx -> {
            sessions.deleteAll(userId(member));
            client.send("AUTH", Map.of("accessToken", token));
            client.await("READY");
        });
        assertThat(client.awaitClose()).isEqualTo(4401);
        await().atMost(Duration.ofSeconds(10)).until(() -> !connections.isOnline(userId(member)));
    }

    @Test
    void messagesFromSuspendedOrSignedOutUsersAreDropped() {
        for (String change : List.of(
                "UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?",
                "DELETE FROM auth_sessions WHERE user_id = ?")) {
            String member = createMember();
            var client = connect(member);
            client.send("SESSION_PROBE", Map.of());
            client.await("SESSION_PROBE");

            jdbc.update(change, userId(member));
            client.send("SESSION_PROBE", Map.of());
            assertThat(client.awaitClose()).isEqualTo(4401);
            assertThat(probe.handled).containsOnlyOnce(userId(member));
        }
    }

    private void assertRejected(String token) {
        var client = open();
        client.send("AUTH", Map.of("accessToken", token));
        assertThat(client.awaitClose()).isEqualTo(4401);
    }

    private RealtimeClient connectWith(String token) {
        var client = open();
        client.send("AUTH", Map.of("accessToken", token));
        client.await("READY");
        return client;
    }

    private UUID sessionId(String token) {
        return UUID.fromString(decoder.decode(token).getClaimAsString("sid"));
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    @TestConfiguration
    static class ProbeConfiguration {
        @Bean
        Probe sessionProbe(com.samgim.realtime.Connections connections) {
            return new Probe(connections);
        }
    }

    static class Probe implements ClientMessageListener {
        final List<Long> handled = new CopyOnWriteArrayList<>();
        private final com.samgim.realtime.Connections connections;

        Probe(com.samgim.realtime.Connections connections) {
            this.connections = connections;
        }

        @Override
        public String type() {
            return "SESSION_PROBE";
        }

        @Override
        public void handle(long userId, JsonNode data) {
            handled.add(userId);
            connections.send(userId, "SESSION_PROBE", Map.of());
        }
    }
}
