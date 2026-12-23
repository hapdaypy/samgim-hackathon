package com.samgim.withdraw;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import com.samgim.support.RealtimeClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 삭제하는 데이터, 남기는 데이터, 상대에게 가는 이벤트. */
@ExtendWith(OutputCaptureExtension.class)
class WithdrawDataIntegrationTest extends WithdrawTestSupport {
    private Path file(String sql, String folder, Object... args) {
        return MEDIA.resolve(folder).resolve( jdbc.queryForObject(sql, String.class, args));
    }

    private void review(String member, String url, long id) throws Exception {
        as(member, json(put(PREFIX + url, id), "{\"rating\": 5, \"text\": \"좋아요\"}"))
                .andExpect(status().is2xxSuccessful());
    }

    private void connectCall(long callId, RealtimeClient member, RealtimeClient trainer) {
        member.send("CALL_CONNECTED", Map.of("callId", callId));
        trainer.send("CALL_CONNECTED", Map.of("callId", callId));
        await().atMost(TIMEOUT).until(() -> number(
                "SELECT count(*) FROM calls WHERE id = ? AND status = 'IN_PROGRESS'", callId) == 1);
    }

    private static boolean isItem(JsonNode data, String kind, long id) {
        return data.get("kind").asString().equals(kind) && data.get("id").asLong() == id;
    }

    @Test
    void memberWithdrawalRemovesEverythingOfTheMemberOnly() throws Exception {
        String trainer = trainer();
        String second = trainer();
        String bystander = member();
        long bystanderThread = thread(bystander, second, video(bystander), analysis(bystander));
        var before = rowCounts();

        String member = member();
        long memberId = userId(member);
        long videoId = video(member);
        long unusedVideoId = video(member);
        long threadId = thread(member, trainer, videoId, analysis(member));
        answer(trainer, threadId);
        long waitingThread = thread(member, second);
        long callId = call(member, trainer);
        var memberClient = connect(member);
        var trainerClient = connect(trainer);
        connectCall(callId, memberClient, trainerClient);
        endCall(member, callId);
        review(member, "/calls/{id}/review", callId);
        long directRequest = direct(member, second);
        jdbc.update("INSERT INTO user_agreements VALUES (?, '1.0', '1.0', now())", memberId);
        verification(member, "SIGNUP");
        jdbc.update("""
                INSERT INTO kakao_tickets (token_hash, kakao_id, email, expires_at)
                VALUES (?, '1', ?, now() + interval '1 hour')
                """, sha256(member), member);
        Path video = file("SELECT storage_key FROM videos WHERE id = ?", "videos", videoId);
        Path unused = file("SELECT storage_key FROM videos WHERE id = ?", "videos", unusedVideoId);
        assertThat(video).exists();
        assertThat(unused).exists();
        var secondClient = connect(second);
        long trainerTotal = number("SELECT sum(credits) FROM credit_entries WHERE trainer_id = ? AND status = 'DONE'",
                userId(trainer));

        withdraw(member).andExpect(status().isNoContent());

        assertNoRowsFor(memberId);
        assertThat(number("SELECT count(*) FROM email_verifications WHERE email = ?", member)).isZero();
        assertThat(number("SELECT count(*) FROM kakao_tickets WHERE email = ?", member)).isZero();
        var after = rowCounts();
        for (String table : List.of("cleanup_jobs", "credit_entries", "auth_sessions", "refresh_tokens")) {
            after.remove(table);
            before.remove(table);
        }
        assertThat(after).isEqualTo(before);

        // 트레이너에게 쌓인 금액만 남는다.
        assertThat(number("""
                SELECT sum(credits) FROM credit_entries WHERE trainer_id = ? AND status = 'DONE'
                  AND member_id IS NULL AND thread_id IS NULL AND call_request_id IS NULL
                """, userId(trainer))).isEqualTo(trainerTotal).isEqualTo(2 * PRICE);
        assertThat(body(as(trainer, get(PREFIX + "/trainers/me/earnings"))).get("total").asLong())
                .isEqualTo(trainerTotal);
        assertThat(number("SELECT count(*) FROM credit_entries WHERE trainer_id = ?", userId(second))).isOne();
        assertThat(number("SELECT count(*) FROM feedback_threads WHERE id = ?", bystanderThread)).isOne();
        assertThat(balance(bystander)).isEqualTo(WALLET - PRICE);

        runCleanup();
        assertThat(video).doesNotExist();
        assertThat(unused).doesNotExist();

        assertThat(trainerClient.await("THREAD_REMOVED").get("threadId").asLong()).isEqualTo(threadId);
        trainerClient.await("REQUEST_REMOVED", data -> isItem(data, "FEEDBACK", threadId));
        assertThat(secondClient.await("THREAD_REMOVED").get("threadId").asLong()).isEqualTo(waitingThread);
        secondClient.await("REQUEST_REMOVED", data -> isItem(data, "DIRECT_CALL", directRequest));
        assertThat(memberClient.awaitClose()).isEqualTo(4401);
    }

    @Test
    void trainerWithdrawalRemovesTheTrainerAndKeepsMembersData(CapturedOutput output) throws Exception {
        String trainer = trainer();
        String member = member();
        long memberId = userId(member);
        long analysisId = analysis(member);
        long videoId = video(member);
        long threadId = thread(member, trainer, videoId, analysisId);
        answer(trainer, threadId);
        review(member, "/feedback-threads/{id}/review", closed(member, trainer, threadId));
        long waitingThread = thread(member, trainer);
        long callId = call(member, trainer);
        endCall(member, callId);
        long directRequest = direct(member, trainer);
        long callRequestId = number("SELECT call_request_id FROM calls WHERE id = ?", callId);
        var image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", image);
        as(trainer, multipart(HttpMethod.PUT, PREFIX + "/trainers/me/photo")
                .file(new MockMultipartFile("file", "me.png", "image/png", image.toByteArray())))
                .andExpect(status().isOk());
        jdbc.update("INSERT INTO trainer_specialties VALUES (?, 'SQUAT')", userId(trainer));
        Path photo = file("SELECT photo_key FROM trainer_profiles WHERE user_id = ?", "photos", userId(trainer));
        Path video = file("SELECT storage_key FROM videos WHERE id = ?", "videos", videoId);
        String code = jdbc.queryForObject("SELECT application_code FROM trainer_profiles WHERE user_id = ?",
                String.class, userId(trainer));
        long trainerId = userId(trainer);
        var client = connect(member);
        long users = number("SELECT count(*) FROM users");

        withdraw(trainer).andExpect(status().isNoContent());

        assertNoRowsFor(trainerId);
        assertThat(number("SELECT count(*) FROM users")).isEqualTo(users - 1);
        for (String table : List.of("feedback_threads", "feedback_messages", "calls", "call_requests",
                "call_assignments", "reviews", "videos")) {
            assertThat(number("SELECT count(*) FROM " + table)).as(table).isZero();
        }
        as(member, get(PREFIX + "/analyses/{id}", analysisId)).andExpect(status().isOk());
        // 묶였던 것은 돌아오고, 이력은 연결만 끊긴다. 답변·통화로 쓴 것은 그대로다.
        assertThat(balance(member)).isEqualTo(WALLET - PRICE);
        assertThat(number("""
                SELECT count(*) FROM credit_entries WHERE member_id = ? AND kind <> 'CHARGE'
                  AND trainer_id IS NULL AND thread_id IS NULL AND call_request_id IS NULL
                """, memberId)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT target FROM cleanup_jobs WHERE kind = 'FORM_DELETE'", String.class))
                .isEqualTo(code);
        runCleanup();
        assertThat(photo).doesNotExist();
        assertThat(video).doesNotExist();

        client.await("THREAD_REMOVED", data -> data.get("threadId").asLong() == threadId);
        client.await("THREAD_REMOVED", data -> data.get("threadId").asLong() == waitingThread);
        client.await("CALL_REQUEST_REMOVED", data -> data.get("id").asLong() == directRequest);
        client.await("CALL_REQUEST_REMOVED", data -> data.get("id").asLong() == callRequestId);
        client.await("CREDIT_UPDATED", data -> data.get("balance").asLong() == WALLET - PRICE);
        assertNothingSent(client, member, "THREAD_UPDATED");
        assertThat(output).doesNotContain("Exception");
    }

    /** 답변한 대화를 끝낸다. */
    private long closed(String member, String trainer, long threadId) throws Exception {
        as(trainer, post(PREFIX + "/feedback-threads/{id}/close-request", threadId)).andExpect(status().isOk());
        as(member, post(PREFIX + "/feedback-threads/{id}/close-request/accept", threadId))
                .andExpect(status().isOk());
        return threadId;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nothingRemainsAfterBothWithdraw(boolean memberFirst) throws Exception {
        String member = member();
        String trainer = trainer();
        answer(trainer, thread(member, trainer));
        thread(member, trainer(), null, null);
        endCall(member, call(member, trainer));
        withdraw(memberFirst ? member : trainer).andExpect(status().isNoContent());
        withdraw(memberFirst ? trainer : member).andExpect(status().isNoContent());
        assertThat(number("SELECT count(*) FROM credit_entries")).isZero();
        assertThat(number("SELECT count(*) FROM credit_wallets")).isZero();
    }

    @Test
    void anotherTrainersAutoCallStaysAndOnlyThisAssignmentGoes() throws Exception {
        String first = trainer();
        connect(first);
        String member = member();
        long requestId = auto(member);
        as(first, post(PREFIX + "/call-assignments/{id}/decline", pendingAssignment(requestId)))
                .andExpect(status().isOk());
        jdbc.update("UPDATE call_requests SET status = 'CANCELED', ended_at = now() WHERE id = ?", requestId);
        jdbc.update("UPDATE credit_entries SET status = 'REFUNDED', refunded_at = now() WHERE kind = 'CALL'");
        String second = trainer();
        connect(second);
        jdbc.update("UPDATE trainer_profiles SET is_available = false WHERE user_id = ?", userId(first));
        long other = auto(member);
        as(second, post(PREFIX + "/call-assignments/{id}/accept", pendingAssignment(other)))
                .andExpect(status().isOk());
        jdbc.update("""
                INSERT INTO call_assignments (call_request_id, trainer_id, status, assigned_at, expires_at,
                                              responded_at)
                VALUES (?, ?, 'DECLINED', now(), now(), now())
                """, other, userId(first));

        withdraw(first).andExpect(status().isNoContent());

        assertThat(number("SELECT count(*) FROM call_requests WHERE id IN (?, ?)", requestId, other)).isEqualTo(2);
        assertThat(number("SELECT count(*) FROM calls WHERE call_request_id = ?", other)).isOne();
        assertThat(number("SELECT count(*) FROM call_assignments")).isOne();
    }

    @Test
    void pendingAssignmentMovesToTheNextTrainerAndStaysHeld() throws Exception {
        String one = trainer();
        String two = trainer();
        connect(one);
        connect(two);
        String member = member();
        long requestId = auto(member);
        String assigned = assignedTrainer(requestId);
        String next = assigned.equals(one) ? two : one;

        withdraw(assigned).andExpect(status().isNoContent());

        assertThat(assignedTrainer(requestId)).isEqualTo(next);
        assertThat(jdbc.queryForObject("SELECT status FROM credit_entries WHERE call_request_id = ?", String.class,
                requestId)).isEqualTo("HELD");
        assertThat(balance(member)).isEqualTo(WALLET - PRICE);

        var client = connect(member);
        withdraw(next).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT status FROM call_requests WHERE id = ?", String.class, requestId))
                .isEqualTo("TIMED_OUT");
        assertThat(balance(member)).isEqualTo(WALLET);
        client.await("CALL_REQUEST_UPDATED", data -> data.get("status").asString().equals("TIMED_OUT"));
        client.await("CREDIT_UPDATED", data -> data.get("balance").asLong() == WALLET);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void withdrawalDuringACallSendsTheEndedCall(boolean byMember, CapturedOutput output) throws Exception {
        String trainer = trainer();
        String member = member();
        long callId = call(member, trainer);
        var memberClient = connect(member);
        var trainerClient = connect(trainer);
        connectCall(callId, memberClient, trainerClient);
        var other = byMember ? trainerClient : memberClient;

        withdraw(byMember ? member : trainer).andExpect(status().isNoContent());

        var ended = other.await("CALL_UPDATED", data -> data.get("status").asString().equals("ENDED"));
        assertThat(ended.get("id").asLong()).isEqualTo(callId);
        assertThat((byMember ? memberClient : trainerClient).awaitClose()).isEqualTo(4401);
        assertThat(number("SELECT count(*) FROM calls")).isZero();
        if (byMember) {
            // 상대 트레이너는 다시 통화를 받을 수 있다.
            other.await("TRAINER_STATUS_CHANGED", data -> data.get("trainerId").asLong() == userId(trainer)
                    && data.get("callStatus").asString().equals("AVAILABLE"));
            call(member(), trainer);
        }
        assertThat(output).doesNotContain("Exception");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void waitingOrReadyRequestsDoNotLeaveTheOtherSideStuck(boolean ready) throws Exception {
        String trainer = trainer();
        String member = member();
        long requestId = direct(member, trainer);
        if (ready) {
            as(trainer, post(PREFIX + "/call-requests/{id}/ready", requestId)).andExpect(status().isOk());
        }
        var client = connect(trainer);

        withdraw(member).andExpect(status().isNoContent());

        client.await("REQUEST_REMOVED", data -> isItem(data, "DIRECT_CALL", requestId));
        String next = member();
        call(next, trainer);
    }

    @Test
    void autoMatchingIsReleasedWhenTheMemberWithdraws() throws Exception {
        String trainer = trainer();
        var client = connect(trainer);
        String member = member();
        long assignmentId = pendingAssignment(auto(member));

        withdraw(member).andExpect(status().isNoContent());

        client.await("REQUEST_REMOVED", data -> isItem(data, "AUTO_CALL", assignmentId));
        // 트레이너는 다음 회원의 배정을 바로 받는다.
        assertThat(assignedTrainer(auto(member()))).isEqualTo(trainer);
    }

    @Test
    void failureRollsBackFilesEventsAndSessions() throws Exception {
        String trainer = trainer();
        String member = member();
        long videoId = video(member);
        long threadId = thread(member, trainer, videoId, null);
        Path video = file("SELECT storage_key FROM videos WHERE id = ?", "videos", videoId);
        var client = connect(trainer);
        String token = accessToken(member);
        var before = rowCounts();
        // users를 참조하는 행이 남으면 마지막 삭제가 실패한다.
        jdbc.execute("CREATE TABLE withdraw_blocker (user_id bigint REFERENCES users (id))");
        try {
            jdbc.update("INSERT INTO withdraw_blocker VALUES (?)", userId(member));
            perform(bearer(json(post(WITHDRAW), WITH_PASSWORD), token)).andExpect(status().isInternalServerError());
        } finally {
            jdbc.execute("DROP TABLE withdraw_blocker");
        }
        assertThat(rowCounts()).isEqualTo(before);
        assertThat(video).exists();
        assertThat(number("SELECT count(*) FROM feedback_threads WHERE id = ? AND status = 'REQUESTED'", threadId))
                .isOne();
        perform(bearer(get(PREFIX + "/users/me"), token)).andExpect(status().isOk());
        assertNothingSent(client, trainer, "THREAD_REMOVED");
        assertNothingSent(client, trainer, "REQUEST_REMOVED");
    }
}
