package com.samgim.call;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = "app.call.peer-left-timeout=2s")
// 짧은 제한 시간의 스케줄러가 남아 다른 테스트의 통화를 끝내지 않게 한다.
@DirtiesContext
class CallIntegrationTest extends RealtimeTestSupport {
    private static final String CALLS = PREFIX + "/calls";
    private static final String REQUESTS = PREFIX + "/call-requests";
    private static final String MEMBER = "member1@example.com";
    private static final String OTHER = "member2@example.com";
    private static final String TRAINER = "trainer1@example.com";
    private static final String OTHER_TRAINER = "trainer2@example.com";
    private static final String UPDATED = "CALL_UPDATED";
    private static final String SIGNAL = "CALL_SIGNAL";
    private static final String CHAT = "CALL_CHAT";
    private static final String STATUS = "TRAINER_STATUS_CHANGED";

    private long member;
    private long trainer;

    @BeforeEach
    void reset() {
        freePrices();
        clean();
        member = userId(MEMBER);
        trainer = userId(TRAINER);
        jdbc.update("UPDATE trainer_profiles SET is_available = true");
    }

    @AfterEach
    void clean() {
        for (String table : List.of("calls", "call_assignments", "call_requests", "analysis_measurements",
                "analyses")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("UPDATE trainer_profiles SET is_available = (user_id <> ?)", userId(OTHER_TRAINER));
    }

    @Test
    void bothParticipantsMustConnect() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long analysis = analysis(member);
        long call = startCall(MEMBER, TRAINER, analysis);

        var created = memberSocket.await(UPDATED);
        assertThat(created.propertyNames()).containsExactly("id", "status", "trainer", "member", "analysisId",
                "createdAt", "connectedAt", "endedAt", "durationSeconds", "endReason",
                "review");
        assertThat(created.get("status").asString()).isEqualTo("CONNECTING");
        assertThat(created.get("analysisId").asLong()).isEqualTo(analysis);
        assertThat(trainerSocket.await(UPDATED)).isEqualTo(created);

        sendConnected(memberSocket, call);
        sendConnected(memberSocket, call);
        flush(memberSocket, call);
        assertThat(callStatus(call)).isEqualTo("CONNECTING");

        sendConnected(trainerSocket, call);
        var connected = memberSocket.await(UPDATED);
        assertThat(connected.get("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(connected.get("connectedAt").isNull()).isFalse();
        assertThat(connected.get("durationSeconds").asLong()).isZero();
        assertThat(trainerSocket.await(UPDATED)).isEqualTo(connected);
        assertThat(detail(TRAINER, call)).isEqualTo(connected);
    }

    @Test
    void endingBeforeConnectionFailsAndAfterConnectionEnds() throws Exception {
        long first = startCall(MEMBER, TRAINER);
        var failed = end(TRAINER, first);
        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("endReason").asString()).isEqualTo("TRAINER_ENDED");
        assertThat(failed.get("endedAt").isNull()).isFalse();
        assertThat(failed.get("durationSeconds").asLong()).isZero();

        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long second = startCall(MEMBER, TRAINER);
        connectCall(second, memberSocket, trainerSocket);
        jdbc.update("UPDATE calls SET connected_at = now() - interval '65 seconds' WHERE id = ?", second);

        var ended = end(MEMBER, second);
        assertThat(ended.get("status").asString()).isEqualTo("ENDED");
        assertThat(ended.get("endReason").asString()).isEqualTo("MEMBER_ENDED");
        assertThat(ended.get("durationSeconds").asLong()).isBetween(65L, 70L);
        assertThat(memberSocket.await(UPDATED, data -> isCall(data, second, "ENDED"))).isEqualTo(ended);
        assertThat(trainerSocket.await(UPDATED, data -> isCall(data, second, "ENDED"))).isEqualTo(ended);
    }

    @Test
    void endIsIdempotentAndConcurrentEndsAgree() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        for (int round = 0; round < 5; round++) {
            long call = startCall(MEMBER, TRAINER);
            connectCall(call, memberSocket, trainerSocket);

            var start = new CountDownLatch(1);
            var results = new ArrayList<CompletableFuture<JsonNode>>();
            for (String email : List.of(MEMBER, TRAINER)) {
                results.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        start.await();
                        return end(email, call);
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }));
            }
            start.countDown();
            var one = results.get(0).get(10, TimeUnit.SECONDS);
            assertThat(results.get(1).get(10, TimeUnit.SECONDS)).isEqualTo(one);
            assertThat(end(MEMBER, call)).isEqualTo(one);
            assertThat(end(TRAINER, call)).isEqualTo(one);

            memberSocket.await(UPDATED, data -> isCall(data, call, "ENDED"));
            assertNoMoreEnded(memberSocket, call);
        }
    }

    @Test
    void connectTimeoutFailsTheCall() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);
        sendConnected(memberSocket, call);
        flush(memberSocket, call);

        expireConnecting(call);

        var failed = memberSocket.await(UPDATED, data -> isCall(data, call, "FAILED"));
        assertThat(failed.get("endReason").asString()).isEqualTo("CONNECT_TIMEOUT");
        assertThat(failed.get("connectedAt").isNull()).isTrue();
        assertThat(trainerSocket.await(UPDATED, data -> isCall(data, call, "FAILED"))).isEqualTo(failed);
    }

    @Test
    void lateConnectedMessageIsIgnored() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);
        sendConnected(memberSocket, call);
        flush(memberSocket, call);
        expireConnecting(call);

        sendConnected(trainerSocket, call);

        memberSocket.await(UPDATED, data -> isCall(data, call, "FAILED"));
        sendConnected(memberSocket, call);
        sendConnected(trainerSocket, call);
        // 끝난 통화의 채팅은 버려지므로 다른 통화로 앞선 메시지의 처리를 기다린다.
        long next = startCall(MEMBER, TRAINER);
        flush(trainerSocket, next);
        flush(memberSocket, next);
        assertThat(callStatus(call)).isEqualTo("FAILED");
        assertThat(detail(MEMBER, call).get("connectedAt").isNull()).isTrue();
    }

    @Test
    void peerLeavingEndsTheCallAfterThirtySeconds() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);
        connectCall(call, memberSocket, trainerSocket);

        Instant left = Instant.now();
        trainerSocket.close();

        var ended = memberSocket.await(UPDATED, data -> isCall(data, call, "ENDED"));
        assertThat(ended.get("endReason").asString()).isEqualTo("PEER_LEFT");
        assertThat(Duration.between(left, Instant.parse(ended.get("endedAt").asString())))
                .isGreaterThanOrEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void reconnectingWithinThirtySecondsKeepsTheCall() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);
        connectCall(call, memberSocket, trainerSocket);

        trainerSocket.close();
        await().atMost(Duration.ofSeconds(5)).until(() -> !connections.isOnline(trainer));
        connect(TRAINER);

        await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(6))
                .until(() -> callStatus(call).equals("IN_PROGRESS"));
    }

    @Test
    void relaysSignalsOnlyToThePeerAndEnforcesSenderRole() throws Exception {
        var memberSocket = connect(MEMBER);
        var memberTab = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        var trainerTab = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);

        memberSocket.send(SIGNAL, signal(call, "ANSWER", Map.of("sdp", "wrong-role")));
        memberSocket.send(SIGNAL, signal(call, "OFFER", Map.of("type", "offer", "sdp", "v=0")));
        for (var socket : List.of(trainerSocket, trainerTab)) {
            var offer = socket.await(SIGNAL);
            assertThat(offer.propertyNames()).containsExactly("callId", "kind", "payload");
            assertThat(offer.get("kind").asString()).isEqualTo("OFFER");
            assertThat(offer.get("payload").get("sdp").asString()).isEqualTo("v=0");
        }

        trainerSocket.send(SIGNAL, signal(call, "OFFER", Map.of("sdp", "wrong-role")));
        trainerSocket.send(SIGNAL, signal(call, "ANSWER", Map.of("sdp", "answer")));
        for (var socket : List.of(memberSocket, memberTab)) {
            assertThat(socket.await(SIGNAL).get("kind").asString()).isEqualTo("ANSWER");
        }

        trainerSocket.send(SIGNAL, Map.of("callId", call, "kind", "READY"));
        var ready = memberSocket.await(SIGNAL);
        assertThat(ready.get("kind").asString()).isEqualTo("READY");
        assertThat(ready.get("payload").isNull()).isTrue();
        memberTab.await(SIGNAL);

        assertNothingSent(memberSocket, MEMBER, SIGNAL);
        assertNothingSent(trainerSocket, TRAINER, SIGNAL);
        assertNothingSent(trainerTab, TRAINER, SIGNAL);
    }

    @Test
    void preservesSignalOrder() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);

        for (int index = 0; index < 100; index++) {
            memberSocket.send(SIGNAL, signal(call, "ICE", Map.of("index", index)));
        }

        for (int index = 0; index < 100; index++) {
            assertThat(trainerSocket.await(SIGNAL).get("payload").get("index").asInt()).isEqualTo(index);
        }
    }

    @Test
    void chatReachesBothWithRoleAndTime() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);
        Instant before = Instant.now().minusSeconds(1);

        memberSocket.send(CHAT, Map.of("callId", call, "text", "잘 들리세요?", "senderRole", "TRAINER"));

        var received = trainerSocket.await(CHAT);
        assertThat(received.propertyNames()).containsExactly("callId", "text", "senderRole", "sentAt");
        assertThat(received.get("callId").asLong()).isEqualTo(call);
        assertThat(received.get("text").asString()).isEqualTo("잘 들리세요?");
        assertThat(received.get("senderRole").asString()).isEqualTo("MEMBER");
        assertThat(Instant.parse(received.get("sentAt").asString())).isBetween(before, Instant.now());
        assertThat(memberSocket.await(CHAT)).isEqualTo(received);

        String longest = "😀".repeat(500);
        trainerSocket.send(CHAT, Map.of("callId", call, "text", longest));
        var reply = memberSocket.await(CHAT);
        assertThat(reply.get("senderRole").asString()).isEqualTo("TRAINER");
        assertThat(reply.get("text").asString()).isEqualTo(longest);
    }

    @Test
    void dropsInvalidChatAndSignals() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);

        for (Object text : List.of("", "   \n", "가".repeat(501), 1, true)) {
            memberSocket.send(CHAT, Map.of("callId", call, "text", text));
        }
        memberSocket.send(CHAT, Map.of("callId", call));
        for (Object callId : List.of(String.valueOf(call), call + 0.5, 999_999)) {
            memberSocket.send(CHAT, Map.of("callId", callId, "text", "버림"));
            memberSocket.send(SIGNAL, Map.of("callId", callId, "kind", "ICE"));
            memberSocket.send("CALL_CONNECTED", Map.of("callId", callId));
        }
        for (Object kind : List.of("HELLO", "ice", 1)) {
            memberSocket.send(SIGNAL, Map.of("callId", call, "kind", kind));
        }
        memberSocket.send(SIGNAL, Map.of("callId", call));
        memberSocket.send("{\"type\":\"CALL_SIGNAL\",\"data\":null}");

        memberSocket.send(SIGNAL, signal(call, "ICE", Map.of("valid", true)));
        assertThat(trainerSocket.await(SIGNAL).get("payload").get("valid").asBoolean()).isTrue();
        assertNothingSent(trainerSocket, TRAINER, SIGNAL);
        assertNothingSent(trainerSocket, TRAINER, CHAT);

        end(MEMBER, call);
        long next = startCall(MEMBER, TRAINER);
        memberSocket.send(CHAT, Map.of("callId", call, "text", "끝난 통화"));
        memberSocket.send(SIGNAL, signal(call, "ICE", Map.of()));
        flush(memberSocket, next);
        assertNothingSent(trainerSocket, TRAINER, SIGNAL);
        assertThat(trainerSocket.await(CHAT).get("callId").asLong()).isEqualTo(next);
        assertNothingSent(trainerSocket, TRAINER, CHAT);
    }

    @Test
    void outsidersCannotReadEndOrSignal() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        var outsider = connect(OTHER);
        var otherTrainer = connect(OTHER_TRAINER);
        long call = startCall(MEMBER, TRAINER);
        long otherCall = startCall(OTHER, OTHER_TRAINER);

        for (String email : List.of(OTHER, OTHER_TRAINER)) {
            assertError(as(email, get(CALLS + "/{id}", call)), 404, "NOT_FOUND");
            assertError(as(email, post(CALLS + "/{id}/end", call)), 404, "NOT_FOUND");
            assertError(as(email, get(CALLS + "/{id}/ice-servers", call)), 404, "NOT_FOUND");
        }
        assertError(as(MEMBER, get(CALLS + "/{id}", 999_999)), 404, "NOT_FOUND");
        assertError(perform(get(CALLS + "/{id}", call)), 401, "UNAUTHORIZED");

        sendConnected(memberSocket, call);
        flush(memberSocket, call);
        trainerSocket.await(CHAT);
        outsider.send("CALL_CONNECTED", Map.of("callId", call));
        outsider.send(SIGNAL, signal(call, "OFFER", Map.of()));
        outsider.send(CHAT, Map.of("callId", call, "text", "끼어들기"));
        flush(outsider, otherCall);

        assertThat(callStatus(call)).isEqualTo("CONNECTING");
        assertNothingSent(memberSocket, MEMBER, SIGNAL);
        assertNothingSent(memberSocket, MEMBER, CHAT);
        assertNothingSent(trainerSocket, TRAINER, SIGNAL);
        assertNothingSent(trainerSocket, TRAINER, CHAT);
        otherTrainer.await(CHAT);
        assertNothingSent(otherTrainer, OTHER_TRAINER, CHAT);
    }

    @Test
    void trainerBecomesAvailableAfterTheCall() throws Exception {
        var memberSocket = connect(MEMBER);
        var trainerSocket = connect(TRAINER);
        long call = startCall(MEMBER, TRAINER);
        memberSocket.await(STATUS, data -> isTrainerStatus(data, "BUSY"));
        assertThat(listedStatus()).isEqualTo("BUSY");
        connectCall(call, memberSocket, trainerSocket);

        end(MEMBER, call);

        memberSocket.await(STATUS, data -> isTrainerStatus(data, "AVAILABLE"));
        assertThat(listedStatus()).isEqualTo("AVAILABLE");
        var next = body(as(MEMBER, json(post(REQUESTS), callBody("{\"mode\":\"AUTO\"}"))).andExpect(status().isCreated()));
        assertThat(next.get("trainer").get("id").asLong()).isEqualTo(trainer);
    }

    @Test
    void historyContainsOnlyEndedCallsInOrder() throws Exception {
        long oldest = insertCall(MEMBER, trainer, "ENDED", "2026-01-01T00:00:00Z");
        long tieFirst = insertCall(MEMBER, trainer, "ENDED", "2026-01-02T00:00:00Z");
        long tieSecond = insertCall(MEMBER, userId(OTHER_TRAINER), "ENDED", "2026-01-02T00:00:00Z");
        insertCall(MEMBER, trainer, "FAILED", "2026-01-03T00:00:00Z");
        insertCall(MEMBER, trainer, "CONNECTING", null);
        long others = insertCall(OTHER, trainer, "ENDED", "2026-01-04T00:00:00Z");

        assertThat(historyIds(MEMBER)).containsExactly(tieSecond, tieFirst, oldest);
        assertThat(historyIds(TRAINER)).containsExactly(others, tieFirst, oldest);

        var page = body(as(MEMBER, get(CALLS)).andExpect(status().isOk()));
        assertThat(page.get("nextCursor").isNull()).isTrue();
        var item = page.get("items").get(0);
        assertThat(item).isEqualTo(detail(MEMBER, tieSecond));
        assertThat(item.get("durationSeconds").asLong()).isEqualTo(90);
        assertThat(item.get("member").get("id").asLong()).isEqualTo(member);
        assertThat(item.get("trainer").get("photoUrl").isNull()).isTrue();

        assertError(as(MEMBER, get(CALLS).param("size", "51")), 400, "INVALID_INPUT");
        assertError(as(MEMBER, get(CALLS).param("cursor", "bad")), 400, "INVALID_INPUT");
    }

    @Test
    void iceServersAreRejectedAfterTheCall() throws Exception {
        long call = startCall(MEMBER, TRAINER);
        for (String email : List.of(MEMBER, TRAINER)) {
            var response = body(as(email, get(CALLS + "/{id}/ice-servers", call)).andExpect(status().isOk()));
            assertThat(response.get("iceServers").size()).isEqualTo(1);
            assertThat(response.get("iceServers").get(0).get("username").isNull()).isTrue();
            assertThat(Instant.parse(response.get("expiresAt").asString()))
                    .isBetween(Instant.now().plusSeconds(3590), Instant.now().plusSeconds(3600));
        }

        end(MEMBER, call);

        assertError(as(MEMBER, get(CALLS + "/{id}/ice-servers", call)), 409, "CALL_ENDED");
        assertError(as(TRAINER, get(CALLS + "/{id}/ice-servers", call)), 409, "CALL_ENDED");
    }

    private long startCall(String memberEmail, String trainerEmail) throws Exception {
        return startCall(memberEmail, trainerEmail, null);
    }

    /** 코치 지정 요청, 지금 가능, 수락을 거쳐 통화를 만든다. */
    private long startCall(String memberEmail, String trainerEmail, Long analysisId) throws Exception {
        var request = new HashMap<String, Object>();
        request.put("mode", "DIRECT");
        request.put("trainerId", userId(trainerEmail));
        request.put("analysisId", analysisId);
        long id = body(as(memberEmail, json(post(REQUESTS), callBody(mapper.writeValueAsString(request))))
                .andExpect(status().isCreated())).get("id").asLong();
        ok(as(trainerEmail, post(REQUESTS + "/{id}/ready", id)));
        return body(ok(as(memberEmail, post(REQUESTS + "/{id}/accept", id)))).get("callId").asLong();
    }

    private static ResultActions ok(ResultActions response) throws Exception {
        return response.andExpect(status().isOk());
    }

    private JsonNode detail(String email, long callId) throws Exception {
        return body(ok(as(email, get(CALLS + "/{id}", callId))));
    }

    private JsonNode end(String email, long callId) throws Exception {
        return body(ok(as(email, post(CALLS + "/{id}/end", callId))));
    }

    private void connectCall(long callId, RealtimeClient memberSocket, RealtimeClient trainerSocket) {
        sendConnected(memberSocket, callId);
        sendConnected(trainerSocket, callId);
        memberSocket.await(UPDATED, data -> isCall(data, callId, "IN_PROGRESS"));
        trainerSocket.await(UPDATED, data -> isCall(data, callId, "IN_PROGRESS"));
    }

    /** 앞서 넘긴 이벤트를 모두 처리한 뒤에도 종료 알림이 더 없는지 확인한다. */
    private void assertNoMoreEnded(RealtimeClient client, long callId) {
        String mark = UUID.randomUUID().toString();
        executor.execute(() -> connections.send(member, "TEST_MARK", Map.of("mark", mark)));
        client.await("TEST_MARK", data -> mark.equals(data.get("mark").asString()));
        assertThat(client.pending(UPDATED)).noneMatch(data -> isCall(data, callId, "ENDED"));
    }

    private static void sendConnected(RealtimeClient client, long callId) {
        client.send("CALL_CONNECTED", Map.of("callId", callId));
    }

    /** 한 연결의 메시지는 차례로 처리되므로, 채팅이 돌아오면 앞서 보낸 것도 처리된 것이다. */
    private static void flush(RealtimeClient client, long callId) {
        String mark = UUID.randomUUID().toString();
        client.send(CHAT, Map.of("callId", callId, "text", mark));
        client.await(CHAT, data -> mark.equals(data.get("text").asString()));
    }

    private void expireConnecting(long callId) {
        jdbc.update("UPDATE calls SET created_at = now() - interval '31 seconds' WHERE id = ?", callId);
    }

    private String callStatus(long callId) {
        return jdbc.queryForObject("SELECT status FROM calls WHERE id = ?", String.class, callId);
    }

    private String listedStatus() throws Exception {
        for (var item : body(ok(as(MEMBER, get(PREFIX + "/trainers")))).get("items")) {
            if (item.get("id").asLong() == trainer) {
                return item.get("callStatus").asString();
            }
        }
        throw new AssertionError("트레이너가 목록에 없습니다.");
    }

    private List<Long> historyIds(String email) throws Exception {
        var ids = new ArrayList<Long>();
        String cursor = null;
        do {
            var request = get(CALLS).param("size", "1");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(ok(as(email, request)));
            page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        return ids;
    }

    private long insertCall(String memberEmail, long trainerId, String status, String endedAt) {
        long request = jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at)
                VALUES (?, ?, 'DIRECT', 'ACCEPTED', now(), now()) RETURNING id
                """, Long.class, userId(memberEmail), trainerId);
        return jdbc.queryForObject("""
                INSERT INTO calls (call_request_id, member_id, trainer_id, status, created_at, connected_at, ended_at)
                VALUES (?, ?, ?, ?, now(), ?::timestamptz - interval '90.9 seconds', ?::timestamptz)
                RETURNING id
                """, Long.class, request, userId(memberEmail), trainerId, status, endedAt, endedAt);
    }

    private long analysis(long userId) {
        return jdbc.queryForObject("""
                INSERT INTO analyses (user_id, exercise, rep_count, analyzer_version, overall_level, feedback_source,
                                      feedback_summary, feedback_tips, created_at)
                VALUES (?, 'SQUAT', 3, '1', 'SLIGHT', 'TEMPLATE', '요약', '[]', now())
                RETURNING id
                """, Long.class, userId);
    }

    private static Map<String, Object> signal(long callId, String kind, Object payload) {
        return Map.of("callId", callId, "kind", kind, "payload", payload);
    }

    private static boolean isCall(JsonNode data, long callId, String status) {
        return data.get("id").asLong() == callId && status.equals(data.get("status").asString());
    }

    private boolean isTrainerStatus(JsonNode data, String callStatus) {
        return data.get("trainerId").asLong() == trainer && callStatus.equals(data.get("callStatus").asString());
    }
}
