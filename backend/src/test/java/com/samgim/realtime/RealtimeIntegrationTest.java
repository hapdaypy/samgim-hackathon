package com.samgim.realtime;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import com.samgim.trainer.TrainerBusySource;
import com.samgim.trainer.TrainerStatusTrigger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RealtimeIntegrationTest extends RealtimeTestSupport {
    private static final String MEMBER = "member1@example.com";
    private static final String TRAINER = "trainer1@example.com";
    private static final String OTHER_TRAINER = "trainer3@example.com";
    private static final String STATUS = "TRAINER_STATUS_CHANGED";

    @Autowired ApplicationEventPublisher events;
    @Autowired TransactionTemplate transaction;
    @Autowired JwtEncoder encoder;
    @Autowired JwtDecoder decoder;
    @Autowired BusyTrainers busy;

    @BeforeEach
    void reset() {
        busy.ids.clear();
        jdbc.update("UPDATE trainer_profiles SET is_available = true WHERE user_id IN (?, ?)",
                userId(TRAINER), userId(OTHER_TRAINER));
    }

    @Test
    void authenticatesAndTracksPresenceAcrossConnections() throws Exception {
        long id = userId(TRAINER);
        var member = connect(MEMBER);
        assertThat(connections.isOnline(id)).isFalse();
        assertThat(connections.offlineSince(id)).isPresent();

        var first = connect(TRAINER);
        var second = connect(TRAINER);
        member.await(STATUS, data -> isStatus(data, id, "AVAILABLE"));
        assertThat(connections.onlineUserIds()).containsExactlyInAnyOrder(id, userId(MEMBER));
        assertThat(connections.offlineSince(id)).isEmpty();
        connections.send(id, "HELLO", Map.of("value", 1));
        assertThat(first.await("HELLO").get("value").asInt()).isOne();
        assertThat(second.await("HELLO").get("value").asInt()).isOne();

        Instant beforeDisconnect = Instant.now().minusSeconds(1);
        first.close();
        first.awaitClose();
        connections.send(id, "HELLO", Map.of("value", 2));
        second.await("HELLO");
        assertThat(connections.isOnline(id)).isTrue();
        assertNothingSent(member, MEMBER, STATUS);
        expectCallStatus(id, "AVAILABLE");

        second.close();
        member.await(STATUS, data -> isStatus(data, id, "OFFLINE"));
        assertThat(connections.isOnline(id)).isFalse();
        assertThat(connections.offlineSince(id)).hasValueSatisfying(
                time -> assertThat(time).isAfter(beforeDisconnect));
        expectCallStatus(id, "OFFLINE");
    }

    @Test
    void closesWith4401ForBadTokenWrongFirstMessageAndTimeout() {
        var badToken = open();
        badToken.send("AUTH", Map.of("accessToken", "not-a-token"));
        assertThat(badToken.awaitClose()).isEqualTo(4401);

        var missingToken = open();
        missingToken.send("AUTH", Map.of());
        assertThat(missingToken.awaitClose()).isEqualTo(4401);

        var wrongType = open();
        wrongType.send("CALL_CHAT", Map.of("accessToken", accessToken(MEMBER)));
        assertThat(wrongType.awaitClose()).isEqualTo(4401);

        var notJson = open();
        notJson.send("AUTH");
        assertThat(notJson.awaitClose()).isEqualTo(4401);

        var silent = open();
        assertThat(silent.awaitClose()).isEqualTo(4401);

        assertThat(connections.onlineUserIds()).isEmpty();
    }

    @Test
    void closesExpiredTokensWith4401() {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .subject(Long.toString(userId(MEMBER)))
                .claim("role", "MEMBER")
                .claim("sid", decoder.decode(accessToken(MEMBER)).getClaimAsString("sid"))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(3))
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        var client = open();
        client.send("AUTH", Map.of("accessToken", token));
        client.await("READY");

        assertThat(client.awaitClose()).isEqualTo(4401);
        await().atMost(Duration.ofSeconds(10)).until(() -> !connections.isOnline(userId(MEMBER)));
    }

    @Test
    void pingsConnectionsAndDropsTheOnesThatStopAnswering() throws IOException {
        long id = userId(MEMBER);
        // pong에 답하는 연결은 시간 제한이 지나도 남는다.
        var answering = connect(TRAINER);
        try (var socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            var in = new DataInputStream(socket.getInputStream());
            handshake(socket.getOutputStream(), in);
            writeText(socket.getOutputStream(), mapper.writeValueAsString(
                    Map.of("type", "AUTH", "data", Map.of("accessToken", accessToken(MEMBER)))));

            int pings = 0;
            while (true) {
                int opcode = in.readUnsignedByte() & 0x0F;
                int length = in.readUnsignedByte();
                byte[] payload = in.readNBytes(length == 126 ? in.readUnsignedShort() : length);
                if (opcode == 9) {
                    pings++;
                } else if (opcode == 8) {
                    assertThat((int) ByteBuffer.wrap(payload).getShort()).isEqualTo(4500);
                    break;
                }
            }
            assertThat(pings).isPositive();
            await().atMost(Duration.ofSeconds(10)).until(() -> !connections.isOnline(id));
        }
        connections.send(userId(TRAINER), "HELLO", Map.of());
        answering.await("HELLO");
    }

    @Test
    void ignoresMalformedMessagesAfterAuth() {
        var client = connect(MEMBER);

        client.send("{");
        client.send("[1,2]");
        client.send("null");
        client.send("{\"type\":1}");
        client.send("UNKNOWN", Map.of());
        client.send("AUTH", Map.of("accessToken", "not-a-token"));
        client.send("TEST_ECHO", Map.of("fail", true));
        client.send("TEST_ECHO", Map.of("value", "살아 있음"));

        var echo = client.await("TEST_ECHO");
        assertThat(echo.get("userId").asLong()).isEqualTo(userId(MEMBER));
        assertThat(echo.get("value").asString()).isEqualTo("살아 있음");
        assertThat(connections.isOnline(userId(MEMBER))).isTrue();
    }

    @Test
    void acceptsEveryConfiguredOrigin() {
        var client = open(APP_ORIGIN);
        client.send("AUTH", Map.of("accessToken", accessToken(MEMBER)));
        client.await("READY");
    }

    @Test
    void rejectsOtherOrigins() {
        assertThatThrownBy(() -> open("http://evil.example"))
                .isInstanceOf(CompletionException.class)
                .cause()
                .isInstanceOfSatisfying(WebSocketHandshakeException.class,
                        exception -> assertThat(exception.getResponse().statusCode()).isEqualTo(403));
        connect(MEMBER);
    }

    @Test
    void broadcastsTrainerStatusOnlyWhenChanged() throws Exception {
        long id = userId(OTHER_TRAINER);
        var member = connect(MEMBER);
        var trainer = connect(OTHER_TRAINER);
        assertThat(member.await(STATUS, data -> isStatus(data, id, "AVAILABLE")).propertyNames())
                .containsExactly("trainerId", "callStatus");
        trainer.await(STATUS, data -> isStatus(data, id, "AVAILABLE"));

        setAvailable(true);
        events.publishEvent(new TrainerStatusTrigger(id));
        events.publishEvent(new TrainerStatusTrigger(userId(MEMBER)));
        assertNothingSent(member, MEMBER, STATUS);

        busy.ids.add(id);
        transaction.executeWithoutResult(transactionStatus -> {
            events.publishEvent(new TrainerStatusTrigger(id));
            transactionStatus.setRollbackOnly();
        });
        assertNothingSent(member, MEMBER, STATUS);

        transaction.executeWithoutResult(transactionStatus -> events.publishEvent(new TrainerStatusTrigger(id)));
        member.await(STATUS, data -> isStatus(data, id, "BUSY"));
        expectCallStatus(id, "BUSY");

        busy.ids.remove(id);
        events.publishEvent(new TrainerStatusTrigger(id));
        member.await(STATUS, data -> isStatus(data, id, "AVAILABLE"));

        setAvailable(false);
        member.await(STATUS, data -> isStatus(data, id, "OFFLINE"));
        // 통화 받기를 끈 채 접속이 끊기면 상태가 그대로라 보내지 않는다.
        trainer.close();
        await().atMost(Duration.ofSeconds(10)).until(() -> !connections.isOnline(id));
        assertNothingSent(member, MEMBER, STATUS);
    }

    @Test
    void eventExecutorRunsInOrderAndSurvivesExceptions() {
        var member = connect(MEMBER);
        long id = userId(MEMBER);

        executor.execute(() -> connections.send(id, "ORDER", Map.of("value", 1)));
        executor.execute(() -> {
            throw new IllegalStateException("테스트 예외");
        });
        executor.execute(() -> connections.broadcast("ORDER", Map.of("value", 2)));

        assertThat(List.of(member.await("ORDER").get("value").asInt(), member.await("ORDER").get("value").asInt()))
                .containsExactly(1, 2);
    }

    private void setAvailable(boolean available) throws Exception {
        as(OTHER_TRAINER, json(put(PREFIX + "/trainers/me/availability"), "{\"available\":" + available + "}"))
                .andExpect(status().isOk());
    }

    private void expectCallStatus(long trainerId, String callStatus) throws Exception {
        as(MEMBER, get(PREFIX + "/trainers/{id}", trainerId)).andExpect(jsonPath("$.callStatus").value(callStatus));
    }

    private static boolean isStatus(JsonNode data, long trainerId, String callStatus) {
        return data.get("trainerId").asLong() == trainerId && callStatus.equals(data.get("callStatus").asString());
    }

    private void handshake(OutputStream out, DataInputStream in) throws IOException {
        out.write(("GET " + PREFIX + "/ws HTTP/1.1\r\nHost: localhost:" + port + "\r\n"
                + "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        var response = new StringBuilder();
        while (!response.toString().endsWith("\r\n\r\n")) {
            response.append((char) in.readUnsignedByte());
        }
        assertThat(response).startsWith("HTTP/1.1 101");
    }

    private static void writeText(OutputStream out, String text) throws IOException {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        // 클라이언트 프레임은 마스크가 필수다. 마스크 값을 0으로 두면 본문이 그대로다.
        out.write(ByteBuffer.allocate(8 + payload.length)
                .put((byte) 0x81)
                .put((byte) (0x80 | 126))
                .putShort((short) payload.length)
                .putInt(0)
                .put(payload)
                .array());
    }

    @TestConfiguration
    static class TestBeans {
        @Bean
        BusyTrainers testBusyTrainers() {
            return new BusyTrainers();
        }

        @Bean
        ClientMessageListener testEchoListener(Connections connections) {
            return new ClientMessageListener() {
                @Override
                public String type() {
                    return "TEST_ECHO";
                }

                @Override
                public void handle(long userId, JsonNode data) {
                    if (data.has("fail")) {
                        throw new IllegalStateException("테스트 예외");
                    }
                    connections.send(userId, "TEST_ECHO",
                            Map.of("userId", userId, "value", data.get("value").asString()));
                }
            };
        }
    }

    static class BusyTrainers implements TrainerBusySource {
        final Set<Long> ids = ConcurrentHashMap.newKeySet();

        @Override
        public Set<Long> busyTrainerIds() {
            return Set.copyOf(ids);
        }
    }
}
