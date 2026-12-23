package com.samgim.audit;

import java.util.List;

import com.samgim.common.Cursors;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** docs/api/03-feedback-chat.md의 동시성과 상태 전이 */
class ChatAuditTest extends AuditSupport {
    private static final int ROUNDS = 5;

    @Test
    void differentFirstQuestionsAtOnceOpenOneThread() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanDatabase();

            var results = race(() -> createThread(MEMBER, TRAINER, message("하나")),
                    () -> createThread(MEMBER, TRAINER, message("둘")));

            assertThat(results).containsExactlyInAnyOrder("201", "409 THREAD_ALREADY_OPEN");
            assertThat(count("feedback_threads")).isEqualTo(1);
        }
    }

    @Test
    void theSameMessageSentTwiceAtOnceIsStoredOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanDatabase();
            long id = acceptedThread();
            var answer = message("답변");

            var results = race(() -> send(TRAINER, id, answer), () -> send(TRAINER, id, answer));

            assertThat(results).containsExactlyInAnyOrder("201", "200");
            assertThat(count("feedback_messages")).isEqualTo(2);
            assertThat(answersUsed(id)).isEqualTo(1);
        }
    }

    @Test
    void oneVideoCannotBeAttachedToTwoThreadsAtOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanDatabase();
            long video = video(MEMBER);

            var results = race(() -> createThread(MEMBER, TRAINER, message("영상").put("videoId", video)),
                    () -> createThread(MEMBER, SECOND_TRAINER, message("영상").put("videoId", video)));

            assertThat(results).containsExactlyInAnyOrder("201", "400 INVALID_INPUT");
            assertThat(count("feedback_threads")).isEqualTo(1);
        }
    }

    @Test
    void acceptAndDeclineAtOnceHaveOneWinner() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanDatabase();
            long id = thread(MEMBER, TRAINER);

            var results = race(() -> threadAction(TRAINER, id, "accept"), () -> threadAction(TRAINER, id, "decline"));

            assertThat(results).containsExactlyInAnyOrder("200", "409 INVALID_STATE");
        }
    }

    @Test
    void agreeingToCloseWhileANewMessageArrivesStaysConsistent() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanDatabase();
            long id = acceptedThread();
            send(TRAINER, id, message("답변")).andExpect(status().isCreated());
            threadAction(TRAINER, id, "close-request").andExpect(status().isOk());

            var results = race(() -> threadAction(MEMBER, id, "close-request/accept"),
                    () -> send(MEMBER, id, message("잠깐만요")));

            // 동의가 먼저면 메시지가 거절되고, 메시지가 먼저면 제안이 사라진다.
            assertThat(results).isIn(List.of("200", "409 THREAD_ENDED"), List.of("409 CLOSE_NOT_REQUESTED", "201"));
        }
    }

    @Test
    void memberAndTrainerSendingAtOnceBothSucceed() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            cleanDatabase();
            long id = acceptedThread();

            var results = race(() -> send(MEMBER, id, message("질문")), () -> send(TRAINER, id, message("답변")));

            assertThat(results).containsExactly("201", "201");
            assertThat(answersUsed(id)).isEqualTo(1);
        }
    }

    @Test
    void textOfExactly2000CharactersIsAcceptedAndUppercaseUuidIsTheSameMessage() throws Exception {
        long id = thread(MEMBER, TRAINER);
        var message = message("가".repeat(2000));
        send(MEMBER, id, message).andExpect(status().isCreated());

        message.put("clientMessageId", message.get("clientMessageId").asString().toUpperCase());
        send(MEMBER, id, message).andExpect(status().isOk());

        assertThat(count("feedback_messages")).isEqualTo(2);
    }

    @Test
    void memberCanAskAgainAfterADecline() throws Exception {
        long declined = thread(MEMBER, TRAINER);
        threadAction(TRAINER, declined, "decline").andExpect(status().isOk());

        assertThat(thread(MEMBER, TRAINER)).isNotEqualTo(declined);
    }

    @Test
    void answerLimitOfOneClosesOnTheFirstAnswer() throws Exception {
        jdbc.update("UPDATE trainer_profiles SET feedback_answer_limit = 1");
        long id = acceptedThread();

        send(TRAINER, id, message("답변")).andExpect(status().isCreated());

        assertError(threadAction(TRAINER, id, "close-request"), 409, "INVALID_STATE");
        assertError(threadAction(MEMBER, id, "close"), 409, "INVALID_STATE");
    }

    @Test
    void messagesRejectACursorFromAnotherList() throws Exception {
        long id = thread(MEMBER, TRAINER);

        assertError(api(MEMBER, get(THREADS + "/{id}/messages", id)
                .param("cursor", Cursors.encode("2026-01-01T00:00:00Z,1"))), 400, "INVALID_INPUT");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private int answersUsed(long threadId) {
        return jdbc.queryForObject("SELECT answers_used FROM feedback_threads WHERE id = ?", Integer.class, threadId);
    }
}
