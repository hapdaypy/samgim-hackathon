package com.samgim.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;

import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ActiveWorkIntegrationTest extends RealtimeTestSupport {
    private static final int PRICE = 1000;
    private static final int WALLET = 100_000;

    private String admin;

    @BeforeEach
    void createAdminAccount() {
        admin = createAdmin();
    }

    // 다른 테스트 클래스가 지갑 없이 대화와 요청을 지우므로 여기서 만든 것은 여기서 지운다.
    @AfterEach
    void removeWork() {
        for (String table : List.of("credit_entries", "credit_wallets", "reports", "calls", "call_assignments",
                "call_requests", "feedback_messages", "feedback_threads")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private String member() {
        String member = createMember();
        jdbc.update("INSERT INTO credit_wallets (member_id, balance) VALUES (?, ?)", userId(member), WALLET);
        return member;
    }

    private String trainer() {
        String trainer = createTrainer();
        jdbc.update("""
                UPDATE trainer_profiles SET call_price = ?, feedback_price = ?, is_available = true WHERE user_id = ?
                """, PRICE, PRICE, userId(trainer));
        return trainer;
    }

    private int balance(String member) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallets WHERE member_id = ?", Integer.class,
                userId(member));
    }

    private ResultActions createThread(String member, String trainer) throws Exception {
        return as(member, json(post(PREFIX + "/feedback-threads"), """
                {"clientMessageId": "%s", "text": "질문", "trainerId": %d, "credits": %d}
                """.formatted(UUID.randomUUID(), userId(trainer), PRICE)));
    }

    private long thread(String member, String trainer) throws Exception {
        return body(createThread(member, trainer).andExpect(status().isCreated())).at("/thread/id").asLong();
    }

    private ResultActions send(String email, long threadId) throws Exception {
        return as(email, json(post(PREFIX + "/feedback-threads/{id}/messages", threadId),
                "{\"clientMessageId\": \"%s\", \"text\": \"이어서\"}".formatted(UUID.randomUUID())));
    }

    private void act(String email, String url, long id) throws Exception {
        as(email, post(PREFIX + url, id)).andExpect(status().isOk());
    }

    private ResultActions createDirect(String member, String trainer) throws Exception {
        return as(member, json(post(PREFIX + "/call-requests"), """
                {"clientRequestId": "%s", "mode": "DIRECT", "trainerId": %d, "credits": %d}
                """.formatted(UUID.randomUUID(), userId(trainer), PRICE)));
    }

    private long direct(String member, String trainer) throws Exception {
        return body(createDirect(member, trainer).andExpect(status().isCreated())).get("id").asLong();
    }

    private long auto(String member) throws Exception {
        return body(as(member, json(post(PREFIX + "/call-requests"), """
                {"clientRequestId": "%s", "mode": "AUTO", "credits": %d}
                """.formatted(UUID.randomUUID(), PRICE))).andExpect(status().isCreated())).get("id").asLong();
    }

    /** 지정 요청을 수락까지 진행해 만든 통화. */
    private long call(String member, String trainer) throws Exception {
        long requestId = direct(member, trainer);
        act(trainer, "/call-requests/{id}/ready", requestId);
        return body(as(member, post(PREFIX + "/call-requests/{id}/accept", requestId))
                .andExpect(status().isOk())).get("callId").asLong();
    }

    private void connectCall(long callId, RealtimeClient member, RealtimeClient trainer) {
        member.send("CALL_CONNECTED", Map.of("callId", callId));
        trainer.send("CALL_CONNECTED", Map.of("callId", callId));
        await().until(() -> "IN_PROGRESS".equals(value("SELECT status FROM calls WHERE id = ?", callId)));
    }

    private String value(String sql, Object... args) {
        return jdbc.queryForObject(sql, String.class, args);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private String threadState(long id) {
        return value("SELECT status || '/' || coalesce(close_reason, '-') FROM feedback_threads WHERE id = ?", id);
    }

    private String requestState(long id) {
        return value("SELECT status FROM call_requests WHERE id = ?", id);
    }

    private String callState(long id) {
        return value("SELECT status || '/' || coalesce(end_reason, '-') FROM calls WHERE id = ?", id);
    }

    private void suspendByAdmin(String email) throws Exception {
        as(admin, json(post(PREFIX + "/admin/users/{id}/suspend", userId(email)),
                "{\"reason\": \"비밀 사유\", \"days\": 7}")).andExpect(status().isOk());
    }

    private void revoke(String trainer) throws Exception {
        as(admin, json(post(PREFIX + "/admin/trainers/{id}/approval", userId(trainer)),
                "{\"action\": \"REVOKE\", \"reason\": \"비밀 사유\", \"expectedStatus\": \"APPROVED\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void memberSuspensionEndsThreadsAndRequestsAndRefundsUnanswered() throws Exception {
        String member = member();
        String first = trainer();
        String second = trainer();
        String third = trainer();
        String fourth = trainer();
        long requested = thread(member, first);
        long waiting = thread(member, second);
        act(second, "/feedback-threads/{id}/accept", waiting);
        long answered = thread(member, third);
        act(third, "/feedback-threads/{id}/accept", answered);
        send(third, answered).andExpect(status().isCreated());
        act(third, "/feedback-threads/{id}/close-request", answered);
        long ended = thread(member, fourth);
        act(fourth, "/feedback-threads/{id}/decline", ended);
        long directRequest = direct(member, first);
        var client = connect(first);
        int before = balance(member);

        suspendByAdmin(member);

        assertThat(threadState(requested)).isEqualTo("CANCELED/-");
        assertThat(threadState(waiting)).isEqualTo("CLOSED/ADMIN_ENDED");
        assertThat(threadState(answered)).isEqualTo("CLOSED/ADMIN_ENDED");
        assertThat(threadState(ended)).isEqualTo("DECLINED/-");
        assertThat(count("""
                SELECT count(*) FROM feedback_threads WHERE id IN (?, ?, ?)
                  AND closed_at IS NOT NULL AND close_requested_at IS NULL
                """, requested, waiting, answered)).isEqualTo(3);
        assertThat(requestState(directRequest)).isEqualTo("CANCELED");
        // 답변한 대화의 크레딧은 확정된 채로 남는다.
        assertThat(balance(member)).isEqualTo(before + 3 * PRICE);
        assertThat(value("SELECT status FROM credit_entries WHERE thread_id = ?", answered)).isEqualTo("DONE");
        var removed = client.await("REQUEST_REMOVED", data -> data.get("kind").asString().equals("DIRECT_CALL"));
        assertThat(removed.get("id").asLong()).isEqualTo(directRequest);
        assertThat(removed.toString()).doesNotContain("비밀 사유");
    }

    @Test
    void memberSuspensionCancelsAutoRequestAndAssignment() throws Exception {
        String member = member();
        String trainer = trainer();
        var client = connect(trainer);
        long requestId = auto(member);

        suspendByAdmin(member);

        assertThat(requestState(requestId)).isEqualTo("CANCELED");
        assertThat(count("""
                SELECT count(*) FROM call_assignments WHERE call_request_id = ? AND status = 'CANCELED'
                  AND responded_at IS NOT NULL
                """, requestId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM call_requests WHERE id = ? AND ended_at IS NOT NULL", requestId))
                .isEqualTo(1);
        assertThat(balance(member)).isEqualTo(WALLET);
        client.await("REQUEST_REMOVED", data -> data.get("kind").asString().equals("AUTO_CALL"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void trainerLosingServiceDeclinesRequestsAndTellsTheMember(boolean suspended) throws Exception {
        String member = member();
        String other = member();
        String trainer = trainer();
        long requested = thread(member, trainer);
        long accepted = thread(other, trainer);
        act(trainer, "/feedback-threads/{id}/accept", accepted);
        long waiting = direct(member, trainer);
        long ready = direct(other, trainer);
        act(trainer, "/call-requests/{id}/ready", ready);
        var client = connect(member);
        String token = accessToken(trainer);
        var socket = connect(trainer);

        if (suspended) {
            suspendByAdmin(trainer);
        } else {
            revoke(trainer);
        }

        assertThat(threadState(requested)).isEqualTo("DECLINED/-");
        assertThat(threadState(accepted)).isEqualTo("CLOSED/ADMIN_ENDED");
        assertThat(requestState(waiting)).isEqualTo("DECLINED");
        assertThat(requestState(ready)).isEqualTo("DECLINED");
        assertThat(balance(member)).isEqualTo(WALLET);
        assertThat(balance(other)).isEqualTo(WALLET);
        assertThat(count("SELECT count(*) FROM trainer_profiles WHERE user_id = ? AND NOT is_available",
                userId(trainer))).isEqualTo(1);
        var thread = client.await("THREAD_UPDATED", data -> data.get("id").asLong() == requested);
        assertThat(thread.toString()).doesNotContain("비밀 사유");
        var request = client.await("CALL_REQUEST_UPDATED", data -> data.get("id").asLong() == waiting);
        assertThat(request.get("status").asString()).isEqualTo("DECLINED");

        var me = perform(get(PREFIX + "/users/me").header("Authorization", "Bearer " + token));
        if (suspended) {
            me.andExpect(status().isUnauthorized());
            assertThat(socket.awaitClose()).isEqualTo(4401);
        } else {
            me.andExpect(status().isOk());
            socket.await("REQUEST_REMOVED", data -> data.get("id").asLong() == waiting);
            socket.await("THREAD_UPDATED", data -> data.get("id").asLong() == accepted);
        }
    }

    @Test
    void trainerAutoAssignmentMovesToTheNextCandidate() throws Exception {
        String member = member();
        String first = trainer();
        String second = trainer();
        var firstClient = connect(first);
        var secondClient = connect(second);
        long requestId = auto(member);

        revoke(first);

        assertThat(value("SELECT status FROM call_assignments WHERE call_request_id = ? AND trainer_id = ?",
                requestId, userId(first))).isEqualTo("CANCELED");
        assertThat(value("SELECT status FROM call_assignments WHERE call_request_id = ? AND trainer_id = ?",
                requestId, userId(second))).isEqualTo("PENDING");
        assertThat(requestState(requestId)).isEqualTo("WAITING");
        assertThat(balance(member)).isEqualTo(WALLET - PRICE);
        firstClient.await("REQUEST_REMOVED");
        secondClient.await("REQUEST_CREATED");

        revoke(second);

        assertThat(requestState(requestId)).isEqualTo("TIMED_OUT");
        assertThat(balance(member)).isEqualTo(WALLET);
    }

    @Test
    void expiredAutoRequestTimesOutInsteadOfMoving() throws Exception {
        String member = member();
        String first = trainer();
        String second = trainer();
        connect(first);
        connect(second);
        long requestId = auto(member);
        jdbc.update("UPDATE call_requests SET expires_at = now() WHERE id = ?", requestId);

        suspendByAdmin(first);

        assertThat(requestState(requestId)).isEqualTo("TIMED_OUT");
        assertThat(count("SELECT count(*) FROM call_assignments WHERE call_request_id = ?", requestId)).isEqualTo(1);
    }

    @Test
    void connectingCallFailsAndKeepsTheAcceptedRequest() throws Exception {
        String member = member();
        String trainer = trainer();
        long callId = call(member, trainer);
        var client = connect(member);

        suspendByAdmin(trainer);

        assertThat(callState(callId)).isEqualTo("FAILED/ADMIN_ENDED");
        assertThat(count("SELECT count(*) FROM calls WHERE id = ? AND ended_at IS NOT NULL", callId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM call_requests WHERE status = 'ACCEPTED' AND member_id = ?",
                userId(member))).isEqualTo(1);
        assertThat(balance(member)).isEqualTo(WALLET);
        var call = client.await("CALL_UPDATED", data -> data.get("status").asString().equals("FAILED"));
        assertThat(call.get("endReason").asString()).isEqualTo("ADMIN_ENDED");
        client.await("TRAINER_STATUS_CHANGED", data -> data.get("trainerId").asLong() == userId(trainer)
                && data.get("callStatus").asString().equals("OFFLINE"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void connectedCallEndsAndOnlyTheOtherSideComesBack(boolean suspendTrainer) throws Exception {
        String member = member();
        String trainer = trainer();
        var memberClient = connect(member);
        var trainerClient = connect(trainer);
        long callId = call(member, trainer);
        connectCall(callId, memberClient, trainerClient);
        String target = suspendTrainer ? trainer : member;
        String peer = suspendTrainer ? member : trainer;
        var peerClient = suspendTrainer ? memberClient : trainerClient;
        String peerToken = accessToken(peer);

        suspendByAdmin(target);

        assertThat(callState(callId)).isEqualTo("ENDED/ADMIN_ENDED");
        assertThat(balance(member)).isEqualTo(WALLET - PRICE);
        peerClient.await("CALL_UPDATED", data -> data.get("status").asString().equals("ENDED"));
        perform(get(PREFIX + "/calls/{id}/ice-servers", callId).header("Authorization", "Bearer " + peerToken))
                .andExpect(status().isConflict());
        for (String type : new String[] {"CALL_SIGNAL", "CALL_CHAT"}) {
            peerClient.send(type, Map.of("callId", callId, "kind", "ICE", "payload", "x", "text", "안녕"));
        }
        peerClient.send("CALL_CONNECTED", Map.of("callId", callId));
        assertNothingSent(peerClient, peer, "CALL_CHAT");
        String expected = suspendTrainer ? "OFFLINE" : "AVAILABLE";
        as(member(), get(PREFIX + "/trainers/{id}", userId(trainer)))
                .andExpect(suspendTrainer ? status().isNotFound() : status().isOk());
        if (!suspendTrainer) {
            as(member(), get(PREFIX + "/trainers/{id}", userId(trainer)))
                    .andExpect(jsonPath("$.callStatus").value(expected));
        }
    }

    @Test
    void acceptedAssignmentStaysAsHistory() throws Exception {
        String member = member();
        String trainer = trainer();
        connect(trainer);
        long requestId = auto(member);
        long assignmentId = jdbc.queryForObject("SELECT id FROM call_assignments WHERE call_request_id = ?",
                Long.class, requestId);
        act(trainer, "/call-assignments/{id}/accept", assignmentId);

        suspendByAdmin(member);

        assertThat(requestState(requestId)).isEqualTo("ACCEPTED");
        assertThat(value("SELECT status FROM call_assignments WHERE id = ?", assignmentId)).isEqualTo("ACCEPTED");
        assertThat(value("SELECT status FROM calls WHERE call_request_id = ?", requestId)).isEqualTo("FAILED");
    }

    @Test
    void warningIsSentToTheTarget() throws Exception {
        String member = member();
        String trainer = trainer();
        long threadId = thread(member, trainer);
        long reportId = body(as(member, json(post(PREFIX + "/reports"), """
                {"targetUserId": %d, "threadId": %d, "callId": null, "reason": "ABUSE"}
                """.formatted(userId(trainer), threadId)))).get("id").asLong();
        var client = connect(trainer);

        as(admin, json(post(PREFIX + "/admin/reports/{id}/resolve", reportId),
                "{\"action\": \"WARN\", \"reason\": \"주의하세요\"}")).andExpect(status().isOk());

        var warning = client.await("ACCOUNT_WARNING");
        assertThat(warning.propertyNames()).containsExactlyInAnyOrder("reason", "warnedAt");
        assertThat(warning.get("reason").asString()).isEqualTo("주의하세요");
    }

    @Test
    void signalsOfACallEndedByRevocationAreDropped() throws Exception {
        String member = member();
        String trainer = trainer();
        var memberClient = connect(member);
        var trainerClient = connect(trainer);
        long callId = call(member, trainer);
        connectCall(callId, memberClient, trainerClient);

        revoke(trainer);
        for (String type : new String[] {"CALL_SIGNAL", "CALL_CHAT"}) {
            memberClient.send(type, Map.of("callId", callId, "kind", "ICE", "payload", "x", "text", "안녕"));
        }
        // 같은 연결의 메시지는 차례로 처리되므로, 뒤에 보낸 새 통화의 채팅이 돌아오면 앞의 것도 처리된 뒤다.
        long next = call(member, trainer());
        memberClient.send("CALL_CHAT", Map.of("callId", next, "text", "표지"));

        memberClient.await("CALL_CHAT", data -> data.get("callId").asLong() == next);
        assertThat(memberClient.pending("CALL_CHAT")).isEmpty();
        assertNothingSent(trainerClient, trainer, "CALL_CHAT");
        assertNothingSent(trainerClient, trainer, "CALL_SIGNAL");
    }

    @Test
    void revokedTrainerKeepsHistoryWithoutMeasurements() throws Exception {
        String member = member();
        String trainer = trainer();
        long analysisId = body(as(member, json(post(PREFIX + "/analyses"),
                new ClassPathResource("analysis/squat-request.json")
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)))
                .andExpect(status().isCreated())).get("id").asLong();
        long threadId = body(as(member, json(post(PREFIX + "/feedback-threads"), """
                {"clientMessageId": "%s", "trainerId": %d, "credits": %d, "analysisId": %d}
                """.formatted(UUID.randomUUID(), userId(trainer), PRICE, analysisId)))
                .andExpect(status().isCreated())).at("/thread/id").asLong();
        act(trainer, "/feedback-threads/{id}/accept", threadId);
        String messages = PREFIX + "/feedback-threads/" + threadId + "/messages";
        as(trainer, get(messages)).andExpect(jsonPath("$.items[0].analysis.id").value(analysisId));

        revoke(trainer);

        as(trainer, get(PREFIX + "/analyses/{id}", analysisId)).andExpect(status().isNotFound());
        as(trainer, get(messages)).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].analysis").doesNotExist());
        for (JsonNode item : body(as(trainer, get(PREFIX + "/trainers/me/requests"))).get("items")) {
            assertThat(item.get("analysis").isNull()).isTrue();
        }
        as(member, get(messages)).andExpect(jsonPath("$.items[0].analysis.id").value(analysisId));

        setApproval(trainer, com.samgim.trainer.ApprovalStatus.APPROVED);
        as(trainer, get(PREFIX + "/analyses/{id}", analysisId)).andExpect(status().isOk());
    }

    @Test
    void suspendedTrainerCannotTurnAvailabilityBackOn() throws Exception {
        String trainer = trainer();
        String token = accessToken(trainer);
        suspendByAdmin(trainer);
        perform(json(put(PREFIX + "/trainers/me/availability"), "{\"available\": true}")
                .header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }

    /**
     * CallLock을 먼저 잡아 두 요청이 인증을 통과한 채 차례로 기다리게 한다. suspendFirst면 정지가 커밋된 뒤에
     * 쓰기가 이어지고, 아니면 쓰기가 먼저 끝나 정지가 정리한다.
     */
    @ParameterizedTest
    @CsvSource({
            "CREATE_THREAD, true", "CREATE_THREAD, false", "CREATE_CALL, true", "CREATE_CALL, false",
            "SEND_MEMBER, true", "SEND_MEMBER, false", "ACCEPT_THREAD, true", "ACCEPT_THREAD, false",
            "READY, true", "READY, false", "THREAD_TO_TRAINER, true", "THREAD_TO_TRAINER, false",
            "CALL_TO_TRAINER, true", "CALL_TO_TRAINER, false"})
    void nothingSurvivesASuspensionOverlappingAWrite(String write, boolean suspendFirst) throws Exception {
        String member = member();
        String trainer = trainer();
        boolean trainerActs = write.equals("ACCEPT_THREAD") || write.equals("READY");
        String target = trainerActs || write.endsWith("_TO_TRAINER") ? trainer : member;
        long threadId = write.equals("SEND_MEMBER") || write.equals("ACCEPT_THREAD") ? thread(member, trainer) : 0;
        long requestId = write.equals("READY") ? direct(member, trainer) : 0;
        String token = accessToken(trainerActs ? trainer : member);
        MockHttpServletRequestBuilder request = switch (write) {
            case "CREATE_THREAD", "THREAD_TO_TRAINER" -> json(post(PREFIX + "/feedback-threads"), """
                    {"clientMessageId": "%s", "text": "질문", "trainerId": %d, "credits": %d}
                    """.formatted(UUID.randomUUID(), userId(trainer), PRICE));
            case "CREATE_CALL", "CALL_TO_TRAINER" -> json(post(PREFIX + "/call-requests"), """
                    {"clientRequestId": "%s", "mode": "DIRECT", "trainerId": %d, "credits": %d}
                    """.formatted(UUID.randomUUID(), userId(trainer), PRICE));
            case "SEND_MEMBER" -> json(post(PREFIX + "/feedback-threads/{id}/messages", threadId),
                    "{\"clientMessageId\": \"%s\", \"text\": \"이어서\"}".formatted(UUID.randomUUID()));
            case "ACCEPT_THREAD" -> post(PREFIX + "/feedback-threads/{id}/accept", threadId);
            default -> post(PREFIX + "/call-requests/{id}/ready", requestId);
        };
        Callable<Integer> writing = () -> perform(request.header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus();
        var suspendRequest = json(post(PREFIX + "/admin/users/{id}/suspend", userId(target)),
                "{\"reason\": \"a\", \"days\": null}")
                .header("Authorization", "Bearer " + accessToken(admin));
        Callable<Integer> suspending = () -> perform(suspendRequest).andReturn().getResponse().getStatus();

        var statuses = suspendFirst ? queued(suspending, writing) : queued(writing, suspending);

        int written = statuses.get(suspendFirst ? 1 : 0);
        assertThat(statuses.get(suspendFirst ? 0 : 1)).isEqualTo(200);
        if (suspendFirst) {
            assertThat(written).isBetween(400, 499);
        } else {
            assertThat(written).isBetween(200, 299);
        }
        assertNothingLeft(target);
        assertThat(balance(member)).isEqualTo(WALLET);
    }

    @Test
    void nothingSurvivesASuspensionRacingALogin() throws Exception {
        String token = accessToken(admin);
        for (int round = 0; round < 6; round++) {
            String member = member();
            var login = json(post(PREFIX + "/auth/login"), """
                    {"email": "%s", "password": "%s", "role": "MEMBER"}
                    """.formatted(member, PASSWORD));
            var suspend = json(post(PREFIX + "/admin/users/{id}/suspend", userId(member)),
                    "{\"reason\": \"a\", \"days\": null}").header("Authorization", "Bearer " + token);

            var statuses = together(() -> perform(login).andReturn().getResponse().getStatus(),
                    () -> perform(suspend).andReturn().getResponse().getStatus());

            assertThat(statuses.get(0)).isIn(200, 403);
            assertThat(statuses.get(1)).isEqualTo(200);
            assertNothingLeft(member);
        }
    }

    private void assertNothingLeft(String email) {
        long id = userId(email);
        assertThat(count("SELECT count(*) FROM auth_sessions WHERE user_id = ?", id)).isZero();
        assertThat(count("""
                SELECT (SELECT count(*) FROM feedback_threads WHERE (member_id = ? OR trainer_id = ?)
                          AND status IN ('REQUESTED', 'WAITING_ANSWER', 'ANSWERED'))
                     + (SELECT count(*) FROM call_requests WHERE (member_id = ? OR trainer_id = ?)
                          AND status IN ('WAITING', 'TRAINER_READY'))
                """, id, id, id, id)).isZero();
    }

    private static List<Integer> together(Callable<Integer> first, Callable<Integer> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = List.of(first, second).stream().map(task -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return task.call();
            })).toList();
            var statuses = new ArrayList<Integer>();
            for (var future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        }
    }

    /** 두 작업이 이 순서로 CallLock을 기다리게 한 뒤 푼다. */
    private List<Integer> queued(Callable<Integer> first, Callable<Integer> second) throws Exception {
        String waiting = "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted";
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var gate = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                jdbc.execute("SELECT pg_advisory_xact_lock(7264001)");
                held.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            var one = pool.submit(first);
            await().until(() -> count(waiting) >= 1);
            var two = pool.submit(second);
            await().until(() -> count(waiting) >= 2);
            release.countDown();
            gate.get(30, TimeUnit.SECONDS);
            return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
        }
    }
}
