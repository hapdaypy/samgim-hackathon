package com.samgim.call;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.samgim.common.Cursors;
import com.samgim.common.Role;
import com.samgim.inbox.InboxKind;
import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import com.samgim.support.ApiTestSupport;
import com.samgim.trainer.TrainerBusySource;
import com.samgim.trainer.TrainerStatusTrigger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@Import(CallRequestIntegrationTest.RecorderConfiguration.class)
class CallRequestIntegrationTest extends ApiTestSupport {
    private static final String REQUESTS = PREFIX + "/call-requests";
    private static final String ASSIGNMENTS = PREFIX + "/call-assignments";
    private static final String MEMBER = "member1@example.com";
    private static final String OTHER = "member2@example.com";
    private static final String FIRST = "trainer1@example.com";
    private static final String SECOND = "trainer2@example.com";
    private static final String THIRD = "trainer3@example.com";
    private static final String AUTO = "{\"mode\":\"AUTO\"}";
    private static final String CREATED = "REQUEST_CREATED";
    private static final String UPDATED = "REQUEST_UPDATED";
    private static final String REMOVED = "REQUEST_REMOVED";
    private static final String MINE = "CALL_REQUEST_UPDATED";
    private static final String CALL = "CALL_UPDATED";

    @MockitoBean Connections connections;
    @Autowired Recorder recorder;
    @Autowired TrainerBusySource busy;
    @Autowired ApplicationEventPublisher publisher;
    @Autowired TransactionTemplate transaction;
    @Autowired EventExecutor executor;

    private final Set<Long> online = ConcurrentHashMap.newKeySet();
    private Map<String, JsonNode> lastData = Map.of();
    private long member;
    private long other;
    private long first;
    private long second;
    private long third;

    @BeforeEach
    void reset() {
        clean();
        member = userId(MEMBER);
        other = userId(OTHER);
        first = userId(FIRST);
        second = userId(SECOND);
        third = userId(THIRD);
        jdbc.update("UPDATE trainer_profiles SET is_available = true");
        online.clear();
        online.addAll(List.of(first, second, third));
        when(connections.onlineUserIds()).thenAnswer(invocation -> Set.copyOf(online));
        clearEvents();
    }

    @AfterEach
    void clean() {
        // 남은 작업이 지우는 데이터를 읽거나 다음 테스트의 mock을 건드리지 않게 한다.
        awaitEvents();
        for (String table : List.of("calls", "call_assignments", "call_requests", "feedback_messages",
                "feedback_threads", "videos", "analysis_measurements", "analyses")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("UPDATE trainer_profiles SET is_available = (user_id <> ?)",
                userId("trainer2@example.com"));
    }

    @Test
    void autoRequestGoesToTheLowestIdThenMovesOnDecline() throws Exception {
        var created = create(MEMBER, AUTO);
        long id = created.get("id").asLong();
        assertThat(created.get("status").asString()).isEqualTo("WAITING");
        assertThat(created.get("trainer").get("id").asLong()).isEqualTo(first);
        assertThat(Duration.between(time(created, "requestedAt"), time(created, "expiresAt")))
                .isEqualTo(Duration.ofMinutes(3));
        long assignment = pending(first);
        assertSent(sent(first, CREATED), sent(member, MINE));

        var declined = act(FIRST, ASSIGNMENTS, assignment, "decline");
        assertThat(declined.get("kind").asString()).isEqualTo("AUTO_CALL");
        assertThat(declined.get("status").asString()).isEqualTo("DECLINED");
        assertThat(request(MEMBER, id).get("trainer").get("id").asLong()).isEqualTo(second);
        assertSent(sent(first, UPDATED), sent(second, CREATED), sent(member, MINE));

        var accepted = act(SECOND, ASSIGNMENTS, pending(second), "accept");
        assertThat(accepted.get("status").asString()).isEqualTo("ACCEPTED");
        long callId = accepted.get("callId").asLong();
        var done = request(MEMBER, id);
        assertThat(done.get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(done.get("callId").asLong()).isEqualTo(callId);
        assertThat(done.get("trainer").get("id").asLong()).isEqualTo(second);
        assertThat(jdbc.queryForObject("SELECT status FROM calls WHERE id = ?", String.class, callId))
                .isEqualTo("CONNECTING");
        assertSent(sent(second, UPDATED), sent(member, MINE), sent(member, CALL), sent(second, CALL));
        assertThat(recorder.events).containsExactly(new CallChanged(callId), new TrainerStatusTrigger(second));
    }

    @Test
    void assignmentTimeoutMovesToTheNextTrainer() throws Exception {
        long id = create(MEMBER, AUTO).get("id").asLong();
        long assignment = pending(first);
        assertThat(jdbc.queryForObject("""
                SELECT EXTRACT(EPOCH FROM expires_at - assigned_at) FROM call_assignments WHERE id = ?
                """, Double.class, assignment)).isEqualTo(30.0);
        clearEvents();

        expireAssignment(assignment);

        assertSent(sent(first, REMOVED), sent(second, CREATED), sent(member, MINE));
        assertThat(assignmentStatus(assignment)).isEqualTo("TIMED_OUT");
        assertThat(request(MEMBER, id).get("trainer").get("id").asLong()).isEqualTo(second);
        assertThat(data(first, REMOVED).toString())
                .isEqualTo("{\"kind\":\"AUTO_CALL\",\"id\":%d}".formatted(assignment));
    }

    @Test
    void autoTimesOutWithoutCandidates() throws Exception {
        online.clear();
        var none = create(MEMBER, AUTO);
        assertThat(none.get("status").asString()).isEqualTo("TIMED_OUT");
        assertThat(none.get("trainer").isNull()).isTrue();
        assertSent(sent(member, MINE));

        online.add(first);
        long later = create(MEMBER, AUTO).get("id").asLong();
        long assignment = pending(first);
        clearEvents();
        act(FIRST, ASSIGNMENTS, assignment, "decline");
        assertThat(request(MEMBER, later).get("status").asString()).isEqualTo("TIMED_OUT");
        assertSent(sent(first, UPDATED), sent(member, MINE));

        online.addAll(List.of(second, third));
        long last = create(MEMBER, AUTO).get("id").asLong();
        long open = pending(first);
        clearEvents();
        jdbc.update("""
                UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?
                """, last);
        expireAssignment(open);
        assertSent(sent(first, REMOVED), sent(member, MINE));
        var timedOut = request(MEMBER, last);
        assertThat(timedOut.get("status").asString()).isEqualTo("TIMED_OUT");
        assertThat(timedOut.get("trainer").isNull()).isTrue();
    }

    @Test
    void assignmentNeverOutlivesTheRequest() throws Exception {
        long id = create(MEMBER, AUTO).get("id").asLong();
        jdbc.update("UPDATE call_requests SET expires_at = now() + interval '10 seconds' WHERE id = ?", id);

        act(FIRST, ASSIGNMENTS, pending(first), "decline");

        assertThat(jdbc.queryForObject("""
                SELECT a.expires_at = r.expires_at FROM call_assignments a
                JOIN call_requests r ON r.id = a.call_request_id WHERE a.id = ?
                """, Boolean.class, pending(second))).isTrue();
    }

    @Test
    void filtersCandidatesByExercisePresenceAndBusyState() throws Exception {
        String bench = "{\"mode\":\"AUTO\",\"exercise\":\"BENCH_PRESS\"}";
        assertThat(create(MEMBER, bench).get("trainer").get("id").asLong()).isEqualTo(second);
        // 응답을 기다리는 배정이 있는 트레이너는 다른 요청에 배정하지 않는다.
        assertThat(create(OTHER, bench).get("trainer").get("id").asLong()).isEqualTo(third);
        jdbc.update("DELETE FROM call_assignments");
        jdbc.update("DELETE FROM call_requests");

        online.remove(second);
        assertThat(create(MEMBER, bench).get("trainer").get("id").asLong()).isEqualTo(third);
        jdbc.update("DELETE FROM call_assignments");
        jdbc.update("DELETE FROM call_requests");

        jdbc.update("UPDATE trainer_profiles SET is_available = false WHERE user_id = ?", third);
        assertThat(create(MEMBER, bench).get("status").asString()).isEqualTo("TIMED_OUT");

        insertCall(OTHER, first, "IN_PROGRESS");
        assertThat(create(MEMBER, AUTO).get("status").asString()).isEqualTo("TIMED_OUT");
        assertThat(busy.busyTrainerIds()).containsExactly(first);
    }

    @Test
    void directRequestReachesOfflineTrainers() throws Exception {
        online.clear();
        jdbc.update("UPDATE trainer_profiles SET is_available = false");
        long analysis = analysis(member);

        var created = create(MEMBER, """
                {"mode":"DIRECT","trainerId":%d,"analysisId":%d,"message":"스쿼트 자세를 봐주세요."}
                """.formatted(second, analysis));

        assertThat(new ArrayList<>(created.propertyNames())).containsExactly("id", "mode", "status", "trainer",
                "exercise", "message", "analysis", "callId", "requestedAt", "expiresAt", "readyExpiresAt");
        assertThat(created.get("status").asString()).isEqualTo("WAITING");
        assertThat(created.get("trainer").get("name").asString()).isEqualTo("최코치");
        assertThat(created.get("analysis").get("overallLevel").asString()).isEqualTo("SLIGHT");
        assertThat(created.get("message").asString()).isEqualTo("스쿼트 자세를 봐주세요.");
        assertThat(Duration.between(time(created, "requestedAt"), time(created, "expiresAt")))
                .isEqualTo(Duration.ofDays(7));
        assertSent(sent(second, CREATED), sent(member, MINE));

        var declined = act(SECOND, REQUESTS, created.get("id").asLong(), "decline");
        assertThat(declined.get("status").asString()).isEqualTo("DECLINED");
        assertSent(sent(second, UPDATED), sent(member, MINE));
        assertThat(recorder.events).isEmpty();
    }

    @Test
    void readyNotifiesMemberAndAcceptCreatesACall() throws Exception {
        long id = direct(MEMBER, first);
        clearEvents();

        var ready = act(FIRST, REQUESTS, id, "ready");
        assertThat(ready.get("status").asString()).isEqualTo("READY");
        var waiting = request(MEMBER, id);
        assertThat(waiting.get("status").asString()).isEqualTo("TRAINER_READY");
        assertThat(ready.get("expiresAt")).isEqualTo(waiting.get("readyExpiresAt"));
        assertSent(sent(first, UPDATED), sent(member, MINE));
        assertThat(data(member, MINE).get("status").asString()).isEqualTo("TRAINER_READY");
        assertThat(recorder.events).containsExactly(new TrainerStatusTrigger(first));
        assertThat(busy.busyTrainerIds()).containsExactly(first);
        clearEvents();

        var accepted = act(MEMBER, REQUESTS, id, "accept");
        assertThat(accepted.get("status").asString()).isEqualTo("ACCEPTED");
        assertThat(accepted.get("readyExpiresAt").isNull()).isTrue();
        long callId = accepted.get("callId").asLong();
        assertSent(sent(first, UPDATED), sent(member, MINE), sent(member, CALL), sent(first, CALL));
        assertThat(recorder.events).containsExactly(new CallChanged(callId), new TrainerStatusTrigger(first));
    }

    @Test
    void readyReturnsToWaitingAfterFiveMinutesAndCanBeRepeated() throws Exception {
        long id = direct(MEMBER, first);
        act(FIRST, REQUESTS, id, "ready");
        assertThat(jdbc.queryForObject("""
                SELECT EXTRACT(EPOCH FROM ready_expires_at - ready_at) FROM call_requests WHERE id = ?
                """, Double.class, id)).isEqualTo(300.0);
        clearEvents();

        expireReady(id);
        assertError(as(MEMBER, post(REQUESTS + "/{id}/accept", id)), 409, "INVALID_STATE");
        await().untilAsserted(() -> assertThat(status(id)).isEqualTo("WAITING"));
        assertSent(sent(first, UPDATED), sent(member, MINE));
        assertThat(data(first, UPDATED).get("status").asString()).isEqualTo("NEW");
        await().untilAsserted(() -> assertThat(recorder.events).containsExactly(new TrainerStatusTrigger(first)));
        assertThat(request(MEMBER, id).get("readyExpiresAt").isNull()).isTrue();

        assertThat(act(FIRST, REQUESTS, id, "ready").get("status").asString()).isEqualTo("READY");
    }

    @Test
    void directExpiresAfterSevenDaysButWaitsForReady() throws Exception {
        long waiting = direct(MEMBER, first);
        long ready = direct(MEMBER, second);
        act(SECOND, REQUESTS, ready, "ready");
        clearEvents();

        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?", ready);
        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?", waiting);
        await().untilAsserted(() -> assertThat(status(waiting)).isEqualTo("EXPIRED"));
        assertSent(sent(first, REMOVED), sent(member, MINE));
        assertThat(status(ready)).isEqualTo("TRAINER_READY");
        clearEvents();

        expireReady(ready);
        await().untilAsserted(() -> assertThat(status(ready)).isEqualTo("EXPIRED"));
        assertSent(sent(second, REMOVED), sent(member, MINE));
        await().untilAsserted(() -> assertThat(recorder.events).containsExactly(new TrainerStatusTrigger(second)));
    }

    @Test
    void readyTrainerIsBusyAndNotAssigned() throws Exception {
        long id = direct(OTHER, first);
        act(FIRST, REQUESTS, id, "ready");

        assertThat(create(MEMBER, AUTO).get("trainer").get("id").asLong()).isEqualTo(second);
        assertThat(busy.busyTrainerIds()).containsExactly(first);
    }

    @Test
    void readyIsRejectedWhileTrainerIsBusy() throws Exception {
        long id = direct(MEMBER, first);
        long another = direct(OTHER, first);
        act(FIRST, REQUESTS, another, "ready");
        assertError(as(FIRST, post(REQUESTS + "/{id}/ready", id)), 409, "TRAINER_BUSY");

        act(OTHER, REQUESTS, another, "cancel");
        create(OTHER, AUTO);
        assertError(as(FIRST, post(REQUESTS + "/{id}/ready", id)), 409, "TRAINER_BUSY");

        jdbc.update("DELETE FROM call_assignments");
        insertCall(OTHER, first, "CONNECTING");
        assertError(as(FIRST, post(REQUESTS + "/{id}/ready", id)), 409, "TRAINER_BUSY");

        jdbc.update("UPDATE calls SET status = 'ENDED'");
        insertCall(MEMBER, second, "CONNECTING");
        assertError(as(FIRST, post(REQUESTS + "/{id}/ready", id)), 409, "CALL_ALREADY_ACTIVE");
    }

    @Test
    void concurrentCancelAndAcceptLetsExactlyOneWin() throws Exception {
        for (int round = 0; round < 5; round++) {
            long auto = create(MEMBER, AUTO).get("id").asLong();
            long assignment = pending(first);
            race(authorized(MEMBER, REQUESTS + "/" + auto + "/cancel"),
                    authorized(FIRST, ASSIGNMENTS + "/" + assignment + "/accept"));
            assertOneWinner(auto);
            jdbc.update("UPDATE calls SET status = 'ENDED'");

            long direct = direct(MEMBER, second);
            act(SECOND, REQUESTS, direct, "ready");
            race(authorized(MEMBER, REQUESTS + "/" + direct + "/cancel"),
                    authorized(MEMBER, REQUESTS + "/" + direct + "/accept"));
            assertOneWinner(direct);
            jdbc.update("UPDATE calls SET status = 'ENDED'");
        }
    }

    @Test
    void acceptingAnOldAssignmentIs409() throws Exception {
        create(MEMBER, AUTO);
        long assignment = pending(first);
        expireAssignment(assignment);
        await().untilAsserted(() -> assertThat(assignmentStatus(assignment)).isEqualTo("TIMED_OUT"));

        assertError(as(FIRST, post(ASSIGNMENTS + "/{id}/accept", assignment)), 409, "INVALID_STATE");
        assertError(as(FIRST, post(ASSIGNMENTS + "/{id}/decline", assignment)), 409, "INVALID_STATE");
    }

    @Test
    void acceptingDirectCancelsTheOpenAutoRequest() throws Exception {
        long direct = direct(MEMBER, third);
        act(THIRD, REQUESTS, direct, "ready");
        long auto = create(MEMBER, AUTO).get("id").asLong();
        long assignment = pending(first);
        clearEvents();

        act(MEMBER, REQUESTS, direct, "accept");

        assertThat(status(auto)).isEqualTo("CANCELED");
        assertThat(assignmentStatus(assignment)).isEqualTo("CANCELED");
        assertSent(sent(third, UPDATED), sent(member, MINE), sent(first, REMOVED), sent(member, MINE),
                sent(member, CALL), sent(third, CALL));
    }

    @Test
    void rejectsDuplicateOpenRequestsAndActiveCalls() throws Exception {
        long auto = create(MEMBER, AUTO).get("id").asLong();
        assertError(submit(MEMBER, AUTO), 409, "REQUEST_ALREADY_OPEN");
        direct(MEMBER, third);
        assertError(submit(MEMBER, "{\"mode\":\"DIRECT\",\"trainerId\":%d}".formatted(third)), 409,
                "REQUEST_ALREADY_OPEN");
        direct(MEMBER, second);
        act(MEMBER, REQUESTS, auto, "cancel");
        assertError(as(MEMBER, post(REQUESTS + "/{id}/cancel", auto)), 409, "INVALID_STATE");

        long ready = direct(OTHER, third);
        act(THIRD, REQUESTS, ready, "ready");
        insertCall(OTHER, first, "IN_PROGRESS");
        assertError(submit(OTHER, AUTO), 409, "CALL_ALREADY_ACTIVE");
        assertError(as(OTHER, post(REQUESTS + "/{id}/accept", ready)), 409, "CALL_ALREADY_ACTIVE");

        jdbc.update("UPDATE calls SET status = 'ENDED'");
        insertCall(MEMBER, third, "IN_PROGRESS");
        assertError(as(OTHER, post(REQUESTS + "/{id}/accept", ready)), 409, "TRAINER_BUSY");
    }

    @Test
    void validatesFieldsForEachMode() throws Exception {
        assertInvalid("{}", "mode");
        assertInvalid("{\"mode\":\"DIRECT\"}", "trainerId");
        assertInvalid("{\"mode\":\"DIRECT\",\"trainerId\":%d,\"exercise\":\"SQUAT\"}".formatted(first), "exercise");
        assertInvalid("{\"mode\":\"AUTO\",\"trainerId\":%d}".formatted(first), "trainerId");
        assertInvalid("{\"mode\":\"AUTO\",\"message\":\"%s\"}".formatted("가".repeat(501)), "message");
        assertInvalid("{\"mode\":\"AUTO\",\"message\":\"a\\u0000\"}", "message");
        assertInvalid("{\"mode\":\"AUTO\",\"analysisId\":%d}".formatted(analysis(other)), "analysisId");
        for (String malformed : List.of("{\"mode\":\"LATER\"}", "{\"mode\":0}",
                "{\"mode\":\"DIRECT\",\"trainerId\":\"%d\"}".formatted(first),
                "{\"mode\":\"AUTO\",\"message\":1}")) {
            assertError(submit(MEMBER, malformed), 400, "INVALID_INPUT");
        }
        assertError(submit(MEMBER, "{\"mode\":\"DIRECT\",\"trainerId\":%d}".formatted(other)), 404, "NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM call_requests", Long.class)).isZero();

        var blank = create(MEMBER, """
                {"mode":"AUTO","message":"   ","trainerId":null,"exercise":null,"analysisId":null}
                """);
        assertThat(blank.get("message").isNull()).isTrue();
    }

    @Test
    void outsidersGet404AndWrongRoleGets403() throws Exception {
        long direct = direct(MEMBER, first);
        for (String action : List.of("cancel", "accept", "ready", "decline")) {
            assertError(as(OTHER, post(REQUESTS + "/{id}/" + action, direct)), 404, "NOT_FOUND");
            assertError(as(SECOND, post(REQUESTS + "/{id}/" + action, direct)), 404, "NOT_FOUND");
        }
        assertError(as(OTHER, get(REQUESTS + "/{id}", direct)), 404, "NOT_FOUND");
        assertError(as(FIRST, get(REQUESTS + "/{id}", direct)), 403, "FORBIDDEN");
        assertError(as(FIRST, post(REQUESTS + "/{id}/cancel", direct)), 403, "FORBIDDEN");
        assertError(as(FIRST, post(REQUESTS + "/{id}/accept", direct)), 403, "FORBIDDEN");
        assertError(as(MEMBER, post(REQUESTS + "/{id}/ready", direct)), 403, "FORBIDDEN");
        assertError(as(MEMBER, post(REQUESTS + "/{id}/decline", direct)), 403, "FORBIDDEN");
        assertError(as(FIRST, get(REQUESTS)), 403, "FORBIDDEN");
        assertError(submit(FIRST, AUTO), 403, "FORBIDDEN");

        long auto = create(MEMBER, AUTO).get("id").asLong();
        long assignment = pending(first);
        assertError(as(FIRST, post(REQUESTS + "/{id}/ready", auto)), 404, "NOT_FOUND");
        assertError(as(FIRST, get(REQUESTS + "/{id}", auto)), 404, "NOT_FOUND");
        assertError(as(SECOND, post(ASSIGNMENTS + "/{id}/accept", assignment)), 404, "NOT_FOUND");
        assertError(as(SECOND, post(ASSIGNMENTS + "/{id}/decline", assignment)), 404, "NOT_FOUND");
        assertError(as(MEMBER, post(ASSIGNMENTS + "/{id}/accept", assignment)), 403, "FORBIDDEN");
    }

    @Test
    void listsAndFiltersOwnRequests() throws Exception {
        long one = direct(MEMBER, first);
        long two = direct(MEMBER, second);
        long three = direct(MEMBER, third);
        direct(OTHER, first);
        jdbc.update("UPDATE call_requests SET requested_at = '2026-01-01T00:00:00Z'");
        act(MEMBER, REQUESTS, one, "cancel");

        var ids = new ArrayList<Long>();
        String cursor = null;
        do {
            var request = get(REQUESTS).param("size", "1");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(as(MEMBER, request));
            page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        assertThat(ids).containsExactly(three, two, one);

        var canceled = body(as(MEMBER, get(REQUESTS).param("status", "CANCELED"))).get("items");
        assertThat(canceled.size()).isEqualTo(1);
        assertThat(canceled.get(0)).isEqualTo(request(MEMBER, one));

        assertError(as(MEMBER, get(REQUESTS).param("status", "NEW")), 400, "INVALID_INPUT");
        assertError(as(MEMBER, get(REQUESTS).param("size", "51")), 400, "INVALID_INPUT");
        assertError(as(MEMBER, get(REQUESTS).param("cursor", Cursors.encode("x"))), 400, "INVALID_INPUT");
    }

    @Test
    void sharedAnalysisFollowsAssignmentAndRequestState() throws Exception {
        long analysis = analysis(member);
        long auto = create(MEMBER, "{\"mode\":\"AUTO\",\"analysisId\":%d}".formatted(analysis)).get("id").asLong();
        assertShared(analysis, FIRST, true);
        assertShared(analysis, SECOND, false);
        act(FIRST, ASSIGNMENTS, pending(first), "decline");
        assertShared(analysis, FIRST, false);
        assertShared(analysis, SECOND, true);
        act(SECOND, ASSIGNMENTS, pending(second), "accept");
        assertShared(analysis, SECOND, true);
        assertThat(status(auto)).isEqualTo("ACCEPTED");

        jdbc.update("UPDATE calls SET status = 'ENDED'");
        String body = "{\"mode\":\"DIRECT\",\"trainerId\":%d,\"analysisId\":%d}".formatted(third, analysis);
        long direct = create(MEMBER, body).get("id").asLong();
        assertShared(analysis, THIRD, true);
        act(THIRD, REQUESTS, direct, "ready");
        assertShared(analysis, THIRD, true);
        act(THIRD, REQUESTS, direct, "decline");
        assertShared(analysis, THIRD, false);

        long again = create(MEMBER, body).get("id").asLong();
        act(MEMBER, REQUESTS, again, "cancel");
        assertShared(analysis, THIRD, false);

        long expiring = create(MEMBER, body).get("id").asLong();
        jdbc.update("UPDATE call_requests SET expires_at = now() - interval '1 second' WHERE id = ?", expiring);
        await().untilAsserted(() -> assertThat(status(expiring)).isEqualTo("EXPIRED"));
        assertShared(analysis, THIRD, false);
    }

    @Test
    void updateForAnItemNoLongerInTheInboxIsSentAsRemoval() {
        transaction.executeWithoutResult(tx -> publisher.publishEvent(
                new CallNotice.Inbox(first, InboxKind.DIRECT_CALL, 999_999, CallNotice.Change.UPDATED)));

        assertSent(sent(first, REMOVED));
    }

    private MockHttpServletRequestBuilder authorized(String email, String url) {
        Role role = Role.valueOf(jdbc.queryForObject("SELECT role FROM users WHERE email = ?", String.class, email));
        String token = tokens.issue(userId(email), role).accessToken();
        return post(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private void race(MockHttpServletRequestBuilder one, MockHttpServletRequestBuilder two) throws Exception {
        var start = new CountDownLatch(1);
        var results = new ArrayList<CompletableFuture<Integer>>();
        for (var request : List.of(one, two)) {
            results.add(CompletableFuture.supplyAsync(() -> {
                try {
                    start.await();
                    return perform(request).andReturn().getResponse().getStatus();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            }));
        }
        start.countDown();
        assertThat(List.of(results.get(0).get(10, TimeUnit.SECONDS), results.get(1).get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(200, 409);
    }

    private void assertOneWinner(long requestId) {
        String status = status(requestId);
        long calls = jdbc.queryForObject("SELECT count(*) FROM calls WHERE call_request_id = ?", Long.class,
                requestId);
        assertThat(status).isIn("ACCEPTED", "CANCELED");
        assertThat(calls).isEqualTo(status.equals("ACCEPTED") ? 1 : 0);
    }

    private ResultActions submit(String email, String body) throws Exception {
        return as(email, json(post(REQUESTS), body));
    }

    private JsonNode create(String email, String body) throws Exception {
        return body(submit(email, body).andExpect(
                MockMvcResultMatchers.status().isCreated()));
    }

    private long direct(String email, long trainerId) throws Exception {
        return create(email, "{\"mode\":\"DIRECT\",\"trainerId\":%d}".formatted(trainerId)).get("id").asLong();
    }

    private JsonNode act(String email, String base, long id, String action) throws Exception {
        return body(as(email, post(base + "/{id}/" + action, id).accept(MediaType.APPLICATION_JSON)).andExpect(
                MockMvcResultMatchers.status().isOk()));
    }

    private JsonNode request(String email, long id) throws Exception {
        return body(as(email, get(REQUESTS + "/{id}", id)));
    }

    private void assertInvalid(String body, String field) throws Exception {
        var response = assertError(submit(MEMBER, body), 400, "INVALID_INPUT");
        assertThat(body(response).get("fieldErrors").get(0).get("field").asString()).isEqualTo(field);
    }

    private void assertShared(long analysisId, String email, boolean shared) throws Exception {
        as(email, get(PREFIX + "/analyses/{id}", analysisId)).andExpect(
                MockMvcResultMatchers.status().is(shared ? 200 : 404));
    }

    private long analysis(long userId) {
        return jdbc.queryForObject("""
                INSERT INTO analyses (user_id, exercise, rep_count, analyzer_version, overall_level, feedback_source,
                                      feedback_summary, feedback_tips, created_at)
                VALUES (?, 'SQUAT', 3, '1', 'SLIGHT', 'TEMPLATE', '요약', '[]', now())
                RETURNING id
                """, Long.class, userId);
    }

    private void insertCall(String memberEmail, long trainerId, String status) {
        long request = jdbc.queryForObject("""
                INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at)
                VALUES (?, ?, 'DIRECT', 'ACCEPTED', now(), now()) RETURNING id
                """, Long.class, userId(memberEmail), trainerId);
        jdbc.update("""
                INSERT INTO calls (call_request_id, member_id, trainer_id, status, created_at)
                VALUES (?, ?, ?, ?, now())
                """, request, userId(memberEmail), trainerId, status);
    }

    private long pending(long trainerId) {
        return jdbc.queryForObject("SELECT id FROM call_assignments WHERE trainer_id = ? AND status = 'PENDING'",
                Long.class, trainerId);
    }

    private void expireAssignment(long assignmentId) {
        jdbc.update("UPDATE call_assignments SET expires_at = now() - interval '1 second' WHERE id = ?",
                assignmentId);
    }

    private void expireReady(long requestId) {
        jdbc.update("UPDATE call_requests SET ready_expires_at = now() - interval '1 second' WHERE id = ?",
                requestId);
    }

    private String status(long requestId) {
        return jdbc.queryForObject("SELECT status FROM call_requests WHERE id = ?", String.class, requestId);
    }

    private String assignmentStatus(long assignmentId) {
        return jdbc.queryForObject("SELECT status FROM call_assignments WHERE id = ?", String.class, assignmentId);
    }

    private static Instant time(JsonNode node, String field) {
        return Instant.parse(node.get(field).asString());
    }

    private static String sent(long userId, String type) {
        return userId + " " + type;
    }

    private List<Object[]> sends() {
        return mockingDetails(connections).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("send"))
                .map(invocation -> invocation.getRawArguments())
                .toList();
    }

    /** 마지막으로 확인한 뒤 보낸 이벤트 전부를 비교하고 비운다. */
    private void assertSent(String... expected) {
        // 스케줄러는 커밋 뒤에야 실행기에 작업을 넣으므로, 비운 뒤에도 올 때까지 다시 확인한다.
        await().untilAsserted(() -> {
            awaitEvents();
            assertThat(sends().stream().map(args -> args[0] + " " + args[1]).toList())
                    .containsExactlyInAnyOrder(expected);
        });
        var data = new LinkedHashMap<String, JsonNode>();
        sends().forEach(args -> data.put(args[0] + " " + args[1], mapper.valueToTree(args[2])));
        lastData = data;
        clearInvocations(connections);
    }

        private JsonNode data(long userId, String type) {
        return lastData.get(sent(userId, type));
    }

    /** 실행기에 이미 들어간 작업이 모두 끝날 때까지 기다린다. */
    private void awaitEvents() {
        CompletableFuture.runAsync(() -> {}, executor::execute).orTimeout(10, TimeUnit.SECONDS).join();
    }

    private void clearEvents() {
        awaitEvents();
        clearInvocations(connections);
        recorder.events.clear();
    }

    @TestConfiguration
    static class RecorderConfiguration {
        @Bean
        Recorder recorder() {
            return new Recorder();
        }
    }

    /** 스케줄러 스레드에서 알린 이벤트까지 모은다. */
    static class Recorder {
        final List<Object> events = new CopyOnWriteArrayList<>();

        @EventListener
        void on(CallChanged event) {
            events.add(event);
        }

        @EventListener
        void on(TrainerStatusTrigger event) {
            events.add(event);
        }
    }
}
