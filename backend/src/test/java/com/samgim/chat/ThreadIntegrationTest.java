package com.samgim.chat;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ThreadIntegrationTest extends ChatTestSupport {
    @Test
    void createsThreadAndReturnsFullFormat() throws Exception {
        long videoId = uploadVideo(MEMBER);
        long analysisId = createAnalysis(MEMBER);
        var request = request(TRAINER, "  무릎 방향이 맞나요?\n").put("videoId", videoId).put("analysisId", analysisId);

        var response = body(create(MEMBER, request).andExpect(status().isCreated()));

        var message = response.get("message");
        var thread = response.get("thread");
        assertThat(message.propertyNames()).containsExactly("id", "senderRole", "text", "video", "analysis", "target",
                "createdAt");
        assertThat(message.get("senderRole").asString()).isEqualTo("MEMBER");
        assertThat(message.get("text").asString()).isEqualTo("  무릎 방향이 맞나요?\n");
        assertThat(message.get("video").propertyNames()).containsExactly("id", "fileName", "durationMs", "url",
                "urlExpiresAt");
        assertThat(message.get("analysis")).isEqualTo(mapper.readTree(
                "{\"id\":%d,\"exercise\":\"SQUAT\",\"overallLevel\":\"SLIGHT\"}".formatted(analysisId)));
        assertThat(message.get("target").isNull()).isTrue();

        String createdAt = message.get("createdAt").asString();
        var expected = mapper.readTree("""
                {"id":%d,"trainer":{"id":%d,"name":"박코치","photoUrl":null},"member":{"id":%d,"name":"김회원"},
                 "status":"REQUESTED","answerLimit":3,"answersUsed":0,"closeRequestedAt":null,"closeReason":null,
                 "lastMessage":{"senderRole":"MEMBER","text":"  무릎 방향이 맞나요?\\n"},
                 "lastMessageAt":"%s","createdAt":"%s","review":null,"payment":null}
                """.formatted(thread.get("id").asLong(), userId(TRAINER), userId(MEMBER), createdAt, createdAt));
        assertThat(thread).isEqualTo(expected);
        assertThat(thread.propertyNames()).containsExactlyElementsOf(expected.propertyNames());
        long id = thread.get("id").asLong();
        assertThat(thread(MEMBER, id)).isEqualTo(expected);
        as(MEMBER, get(THREADS)).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        var listed = body(as(MEMBER, get(THREADS + "/{id}/messages", id))).get("items").get(0);
        assertThat(listed.get("id")).isEqualTo(message.get("id"));
        assertThat(listed.get("analysis")).isEqualTo(message.get("analysis"));

        // 첨부만 보낸 메시지는 text가 null이다.
        var attachmentOnly = message("   ").put("analysisId", analysisId);
        send(MEMBER, id, attachmentOnly).andExpect(status().isCreated())
                .andExpect(jsonPath("$.message.text").value(nullValue()))
                .andExpect(jsonPath("$.thread.lastMessage.text").value(nullValue()));
    }

    @Test
    void retriedCreateReturnsTheSameThread() throws Exception {
        var request = request(TRAINER, "질문").put("videoId", uploadVideo(MEMBER));
        var first = body(create(MEMBER, request).andExpect(status().isCreated()));

        var again = body(create(MEMBER, request).andExpect(status().isOk()));

        assertThat(again.get("thread")).isEqualTo(first.get("thread"));
        assertThat(again.get("message").get("id")).isEqualTo(first.get("message").get("id"));
        assertThat(count("feedback_threads")).isEqualTo(1);
        assertThat(count("feedback_messages")).isEqualTo(1);

        // 첫 메시지가 아닌 ID는 대화 요청에 다시 쓸 수 없다.
        long id = first.get("thread").get("id").asLong();
        var second = message("추가 질문");
        send(MEMBER, id, second).andExpect(status().isCreated());
        assertError(create(MEMBER, second.put("trainerId", userId(OTHER_TRAINER))), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("clientMessageId"));
    }

    @Test
    void concurrentRetriesCreateOneThread() throws Exception {
        for (int round = 0; round < 5; round++) {
            cleanChat();
            var request = request(TRAINER, "질문");

            var responses = together(() -> create(MEMBER, request), () -> create(MEMBER, request));

            assertThat(responses.stream().map(ChatTestSupport::statusOf)).containsExactlyInAnyOrder(200, 201);
            assertThat(body(responses.get(0)).get("thread")).isEqualTo(body(responses.get(1)).get("thread"));
            assertThat(count("feedback_threads")).isEqualTo(1);
        }
    }

    @Test
    void rejectsSecondOpenThreadButAllowsAnotherTrainer() throws Exception {
        long id = createThread(MEMBER, TRAINER);
        assertError(create(MEMBER, request(TRAINER, "또 질문")), 409, "THREAD_ALREADY_OPEN");
        act(TRAINER, id, "accept").andExpect(status().isOk());
        assertError(create(MEMBER, request(TRAINER, "또 질문")), 409, "THREAD_ALREADY_OPEN");
        send(TRAINER, id, message("답변")).andExpect(status().isCreated());
        assertError(create(MEMBER, request(TRAINER, "또 질문")), 409, "THREAD_ALREADY_OPEN");

        createThread(MEMBER, OTHER_TRAINER);
        createThread(OTHER_MEMBER, TRAINER);
    }

    @Test
    void unknownTrainerReturns404() throws Exception {
        assertError(create(MEMBER, message("질문").put("trainerId", 999999)), 404, "NOT_FOUND");
        assertError(create(MEMBER, request(OTHER_MEMBER, "질문")), 404, "NOT_FOUND");
    }

    @Test
    void acceptDeclineCancelOnlyFromRequested() throws Exception {
        long accepted = createThread(MEMBER, TRAINER);
        act(TRAINER, accepted, "accept").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_ANSWER"));
        long declined = createThread(MEMBER, OTHER_TRAINER);
        act(OTHER_TRAINER, declined, "decline").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECLINED"));
        long canceled = createThread(MEMBER, THIRD_TRAINER);
        act(MEMBER, canceled, "cancel").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELED"));

        for (var thread : List.of(List.of(accepted, TRAINER), List.of(declined, OTHER_TRAINER),
                List.of(canceled, THIRD_TRAINER))) {
            long id = (long) thread.get(0);
            String trainer = (String) thread.get(1);
            assertError(act(trainer, id, "accept"), 409, "INVALID_STATE");
            assertError(act(trainer, id, "decline"), 409, "INVALID_STATE");
            assertError(act(MEMBER, id, "cancel"), 409, "INVALID_STATE");
        }
        for (long ended : List.of(declined, canceled)) {
            assertError(send(MEMBER, ended, message("질문")), 409, "THREAD_ENDED");
            assertError(act(MEMBER, ended, "close"), 409, "INVALID_STATE");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feedback_threads WHERE closed_at IS NOT NULL",
                Integer.class)).isEqualTo(2);
    }

    @Test
    void concurrentCancelAndAcceptLetsExactlyOneWin() throws Exception {
        for (int round = 0; round < 5; round++) {
            cleanChat();
            long id = createThread(MEMBER, TRAINER);

            var responses = together(() -> act(MEMBER, id, "cancel"), () -> act(TRAINER, id, "accept"));

            assertThat(responses.stream().map(ChatTestSupport::statusOf)).containsExactlyInAnyOrder(200, 409);
            assertThat(thread(MEMBER, id).get("status").asString())
                    .isEqualTo(statusOf(responses.getFirst()) == 200 ? "CANCELED" : "WAITING_ANSWER");
        }
    }

    @Test
    void memberMessagesDoNotUseAnswers() throws Exception {
        long id = createThread(MEMBER, TRAINER);
        send(MEMBER, id, message("추가 질문")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.thread.status").value("REQUESTED"));
        assertError(send(TRAINER, id, message("답변")), 409, "THREAD_NOT_ACCEPTED");
        act(TRAINER, id, "accept").andExpect(status().isOk());
        send(MEMBER, id, message("하나 더")).andExpect(jsonPath("$.thread.status").value("WAITING_ANSWER"))
                .andExpect(jsonPath("$.thread.answersUsed").value(0));

        send(TRAINER, id, message("답변")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.message.senderRole").value("TRAINER"))
                .andExpect(jsonPath("$.thread.status").value("ANSWERED"))
                .andExpect(jsonPath("$.thread.answersUsed").value(1));
        send(MEMBER, id, message("다시 질문")).andExpect(jsonPath("$.thread.status").value("WAITING_ANSWER"))
                .andExpect(jsonPath("$.thread.answersUsed").value(1));
    }

    @Test
    void lastAnswerClosesTheThread() throws Exception {
        limit(2);
        long id = acceptedThread();
        send(TRAINER, id, message("첫 답변")).andExpect(jsonPath("$.thread.status").value("ANSWERED"));

        send(TRAINER, id, message("마지막 답변")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.thread.status").value("CLOSED"))
                .andExpect(jsonPath("$.thread.closeReason").value("LIMIT_REACHED"))
                .andExpect(jsonPath("$.thread.answersUsed").value(2));

        assertError(send(TRAINER, id, message("더")), 409, "THREAD_ENDED");
        assertError(send(MEMBER, id, message("더")), 409, "THREAD_ENDED");
        assertThat(jdbc.queryForObject("SELECT closed_at = last_message_at FROM feedback_threads", Boolean.class))
                .isTrue();
    }

    @Test
    void concurrentLastAnswersNeverExceedTheLimit() throws Exception {
        for (int round = 0; round < 5; round++) {
            cleanChat();
            limit(1);
            long id = acceptedThread();
            var first = message("답변 1");
            var second = message("답변 2");

            var responses = together(() -> send(TRAINER, id, first), () -> send(TRAINER, id, second));

            assertThat(responses.stream().map(ChatTestSupport::statusOf)).containsExactlyInAnyOrder(201, 409);
            assertThat(thread(MEMBER, id).get("answersUsed").asInt()).isEqualTo(1);
            assertThat(count("feedback_messages")).isEqualTo(2);
        }
    }

    @Test
    void answerLimitIsFixedWhenRequested() throws Exception {
        limit(2);
        long id = acceptedThread();
        limit(5);

        send(TRAINER, id, message("답변")).andExpect(jsonPath("$.thread.answerLimit").value(2));
        send(TRAINER, id, message("답변")).andExpect(jsonPath("$.thread.status").value("CLOSED"));
        create(MEMBER, request(TRAINER, "새 질문")).andExpect(jsonPath("$.thread.answerLimit").value(5));
    }

    @Test
    void closeProposalNeedsAnAnswerAndMemberConsent() throws Exception {
        long id = createThread(MEMBER, TRAINER);
        assertError(act(TRAINER, id, "close-request"), 409, "INVALID_STATE");
        assertError(act(MEMBER, id, "close"), 409, "INVALID_STATE");
        act(TRAINER, id, "accept").andExpect(status().isOk());
        assertError(act(TRAINER, id, "close-request"), 409, "ANSWER_REQUIRED");
        assertError(act(MEMBER, id, "close-request/accept"), 409, "CLOSE_NOT_REQUESTED");
        assertError(act(MEMBER, id, "close-request/decline"), 409, "CLOSE_NOT_REQUESTED");
        send(TRAINER, id, message("답변")).andExpect(status().isCreated());

        var proposed = body(act(TRAINER, id, "close-request").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANSWERED"))
                .andExpect(jsonPath("$.closeRequestedAt").value(notNullValue())));
        assertThat(body(act(TRAINER, id, "close-request").andExpect(status().isOk()))).isEqualTo(proposed);

        act(MEMBER, id, "close-request/accept").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closeReason").value("MEMBER_AGREED"))
                .andExpect(jsonPath("$.closeRequestedAt").value(nullValue()));
        assertError(act(MEMBER, id, "close-request/accept"), 409, "INVALID_STATE");
        assertError(act(TRAINER, id, "close-request"), 409, "INVALID_STATE");
    }

    @Test
    void newMessageClearsTheProposal() throws Exception {
        long id = acceptedThread();
        send(TRAINER, id, message("답변")).andExpect(status().isCreated());
        for (String sender : List.of(MEMBER, TRAINER)) {
            act(TRAINER, id, "close-request").andExpect(status().isOk());

            send(sender, id, message("새 메시지")).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.thread.closeRequestedAt").value(nullValue()));

            assertError(act(MEMBER, id, "close-request/accept"), 409, "CLOSE_NOT_REQUESTED");
        }
    }

    @Test
    void decliningKeepsTheThreadOpen() throws Exception {
        long id = acceptedThread();
        send(TRAINER, id, message("답변")).andExpect(status().isCreated());
        act(TRAINER, id, "close-request").andExpect(status().isOk());

        act(MEMBER, id, "close-request/decline").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANSWERED"))
                .andExpect(jsonPath("$.closeRequestedAt").value(nullValue()));
        send(MEMBER, id, message("계속 질문")).andExpect(status().isCreated());
    }

    @Test
    void memberCanEndAndRequestAgain() throws Exception {
        long id = acceptedThread();
        send(TRAINER, id, message("답변")).andExpect(status().isCreated());
        act(TRAINER, id, "close-request").andExpect(status().isOk());

        act(MEMBER, id, "close").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closeReason").value("MEMBER_ENDED"))
                .andExpect(jsonPath("$.closeRequestedAt").value(nullValue()));

        assertError(act(MEMBER, id, "close"), 409, "INVALID_STATE");
        assertThat(createThread(MEMBER, TRAINER)).isNotEqualTo(id);
    }

    @Test
    void retriedMessageReturnsTheOriginalEvenAfterClosing() throws Exception {
        limit(1);
        long id = acceptedThread();
        var question = message("질문");
        var sentQuestion = body(send(MEMBER, id, question).andExpect(status().isCreated()));
        var answer = message("답변");
        var sent = body(send(TRAINER, id, answer).andExpect(status().isCreated()));

        var again = body(send(TRAINER, id, answer).andExpect(status().isOk()));
        assertThat(again).isEqualTo(sent);
        assertThat(again.get("thread").get("status").asString()).isEqualTo("CLOSED");
        assertThat(body(send(MEMBER, id, question).andExpect(status().isOk())).get("message"))
                .isEqualTo(sentQuestion.get("message"));
        assertThat(count("feedback_messages")).isEqualTo(3);
    }

    @Test
    void reusedClientMessageIdInAnotherThreadIs400() throws Exception {
        long first = createThread(MEMBER, TRAINER);
        long second = createThread(MEMBER, OTHER_TRAINER);
        var message = message("질문");
        send(MEMBER, first, message).andExpect(status().isCreated());

        assertError(send(MEMBER, second, message), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("clientMessageId"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("이미 사용한 메시지 ID입니다."));
    }

    @Test
    void validatesRoleSpecificFields() throws Exception {
        long myVideo = uploadVideo(MEMBER);
        long myAnalysis = createAnalysis(MEMBER);
        long othersVideo = uploadVideo(OTHER_MEMBER);
        long othersAnalysis = createAnalysis(OTHER_MEMBER);
        long usedVideo = uploadVideo(MEMBER);
        long elsewhereVideo = uploadVideo(MEMBER);
        create(MEMBER, request(OTHER_TRAINER, "다른 대화").put("videoId", elsewhereVideo))
                .andExpect(status().isCreated());
        long id = acceptedThread();
        send(MEMBER, id, message("영상").put("videoId", usedVideo)).andExpect(status().isCreated());

        String base64 = Base64.getEncoder().withoutPadding().encodeToString(new byte[16]);
        for (String sender : List.of(MEMBER, TRAINER)) {
            for (ObjectNode body : List.of(message("글").without("clientMessageId"),
                    message("글").put("clientMessageId", base64), message("글").put("clientMessageId", "1-2-3-4-5"))) {
                invalid(sender, id, body, "clientMessageId");
            }
            invalid(sender, id, message("가".repeat(2001)), "text");
            invalid(sender, id, message("a\u0000b"), "text");
            invalid(sender, id, message("글").put("videoId", 0), "videoId");
            invalid(sender, id, message("글").put("analysisId", -1), "analysisId");
            for (ObjectNode body : List.of(message("글").put("clientMessageId", 1), message("글").put("text", 1),
                    message("글").put("videoId", "71"), message("글").put("videoId", 71.0),
                    message("글").put("analysisId", true))) {
                assertError(send(sender, id, body), 400, "INVALID_INPUT").andExpect(jsonPath("$.fieldErrors", empty()));
            }
        }

        invalid(MEMBER, id, message("  "), "text");
        invalid(MEMBER, id, message(null), "text");
        invalid(MEMBER, id, target(message("글"), usedVideo, 0), "target");
        for (long video : List.of(othersVideo, usedVideo, elsewhereVideo, 999999L)) {
            invalid(MEMBER, id, message("글").put("videoId", video), "videoId");
        }
        for (long analysis : List.of(othersAnalysis, 999999L)) {
            invalid(MEMBER, id, message("글").put("analysisId", analysis), "analysisId");
        }

        invalid(TRAINER, id, message("  "), "text");
        invalid(TRAINER, id, message(null), "text");
        invalid(TRAINER, id, message("글").put("videoId", myVideo), "videoId");
        invalid(TRAINER, id, message("글").put("analysisId", myAnalysis), "analysisId");
        invalid(TRAINER, id, target(message("글"), null, 0), "target.videoId");
        invalid(TRAINER, id, target(message("글"), usedVideo, null), "target.timeMs");
        for (long video : List.of(myVideo, elsewhereVideo, othersVideo)) {
            invalid(TRAINER, id, target(message("글"), video, 0), "target.videoId");
        }
        invalid(TRAINER, id, target(message("글"), usedVideo, -1), "target.timeMs");
        invalid(TRAINER, id, target(message("글"), usedVideo, 14201), "target.timeMs");
        assertThat(count("feedback_messages")).isEqualTo(3);

        // 대화 요청도 같은 회원 규칙을 쓴다.
        for (var body : List.of(
                request(THIRD_TRAINER, " "), request(THIRD_TRAINER, "글").put("videoId", usedVideo),
                request(THIRD_TRAINER, "글").put("analysisId", othersAnalysis),
                target(request(THIRD_TRAINER, "글"), usedVideo, 0),
                message("글"), message("글").put("trainerId", 0))) {
            assertError(create(MEMBER, body), 400, "INVALID_INPUT");
        }
        assertError(create(MEMBER, message("글").put("trainerId", "10")), 400, "INVALID_INPUT");
        assertThat(count("feedback_threads")).isEqualTo(2);

        send(TRAINER, id, target(message("끝 장면"), usedVideo, 14200)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.message.target.videoId").value(usedVideo))
                .andExpect(jsonPath("$.message.target.timeMs").value(14200));
        send(MEMBER, id, message("😀".repeat(2000)).putNull("videoId").putNull("target"))
                .andExpect(status().isCreated());
        send(MEMBER, id, message(null).put("videoId", myVideo)).andExpect(status().isCreated());
    }

    @Test
    void outsidersGet404AndWrongRoleGets403() throws Exception {
        long id = createThread(MEMBER, TRAINER);
        for (String outsider : List.of(OTHER_MEMBER, OTHER_TRAINER)) {
            assertError(as(outsider, get(THREADS + "/{id}", id)), 404, "NOT_FOUND");
            assertError(as(outsider, get(THREADS + "/{id}/messages", id)), 404, "NOT_FOUND");
            assertError(send(outsider, id, message("글")), 404, "NOT_FOUND");
            for (String action : List.of("accept", "decline", "cancel", "close", "close-request",
                    "close-request/accept", "close-request/decline")) {
                assertError(act(outsider, id, action), 404, "NOT_FOUND");
            }
        }
        for (String action : List.of("accept", "decline", "close-request")) {
            assertError(act(MEMBER, id, action), 403, "FORBIDDEN");
        }
        for (String action : List.of("cancel", "close", "close-request/accept", "close-request/decline")) {
            assertError(act(TRAINER, id, action), 403, "FORBIDDEN");
        }
        assertError(create(TRAINER, request(OTHER_TRAINER, "글")), 403, "FORBIDDEN");
        assertError(as(MEMBER, get(THREADS + "/{id}", 999999)), 404, "NOT_FOUND");
        assertError(act(TRAINER, 999999, "accept"), 404, "NOT_FOUND");
        assertError(perform(get(THREADS)), 401, "UNAUTHORIZED");
        assertError(perform(post(THREADS + "/{id}/accept", id)), 401, "UNAUTHORIZED");
    }

    @Test
    void trainerSeesRequestBeforeAcceptingButNotAfterDeclining() throws Exception {
        for (String action : List.of("decline", "cancel")) {
            long id = createThread(MEMBER, TRAINER);
            thread(TRAINER, id);
            as(TRAINER, get(THREADS + "/{id}/messages", id)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1));

            act(action.equals("cancel") ? MEMBER : TRAINER, id, action).andExpect(status().isOk());

            assertError(as(TRAINER, get(THREADS + "/{id}", id)), 404, "NOT_FOUND");
            assertError(as(TRAINER, get(THREADS + "/{id}/messages", id)), 404, "NOT_FOUND");
            assertError(send(TRAINER, id, message("답변")), 404, "NOT_FOUND");
            assertError(act(TRAINER, id, "accept"), 409, "INVALID_STATE");
            assertError(act(TRAINER, id, "close-request"), 409, "INVALID_STATE");
            thread(MEMBER, id);
            as(MEMBER, get(THREADS + "/{id}/messages", id)).andExpect(status().isOk());
        }
    }

    @Test
    void listsByStateForEachRole() throws Exception {
        long requested = createThread(MEMBER, TRAINER);
        long waiting = createThread(OTHER_MEMBER, TRAINER);
        act(TRAINER, waiting, "accept").andExpect(status().isOk());
        long declined = createThread(MEMBER, OTHER_TRAINER);
        act(OTHER_TRAINER, declined, "decline").andExpect(status().isOk());
        long closed = createThread(MEMBER, THIRD_TRAINER);
        act(THIRD_TRAINER, closed, "accept").andExpect(status().isOk());
        act(MEMBER, closed, "close").andExpect(status().isOk());

        assertIds(MEMBER, null, closed, declined, requested);
        assertIds(MEMBER, "OPEN", requested);
        assertIds(MEMBER, "ENDED", closed, declined);
        assertIds(TRAINER, null, waiting);
        assertIds(TRAINER, "OPEN", waiting);
        assertIds(TRAINER, "ENDED");
        assertIds(OTHER_TRAINER, null);
        assertIds(THIRD_TRAINER, "ENDED", closed);
        for (String state : List.of("open", "CLOSED", "")) {
            assertError(as(MEMBER, get(THREADS).param("state", state)), 400, "INVALID_INPUT");
        }
    }

    @Test
    void paginatesThreadsAndMessagesWithoutGaps() throws Exception {
        var ids = new ArrayList<Long>();
        for (int index = 0; index < 5; index++) {
            long id = createThread(MEMBER, TRAINER);
            act(MEMBER, id, "cancel").andExpect(status().isOk());
            ids.add(id);
        }
        var same = Instant.parse("2026-01-01T00:00:00.123456Z").atOffset(ZoneOffset.UTC);
        jdbc.update("UPDATE feedback_threads SET last_message_at = ? WHERE id <> ?", same, ids.get(2));
        var expected = new ArrayList<>(ids.reversed());
        expected.remove(ids.get(2));
        expected.addFirst(ids.get(2));
        assertThat(collect(THREADS)).containsExactlyElementsOf(expected);

        long id = createThread(MEMBER, OTHER_TRAINER);
        for (int index = 0; index < 4; index++) {
            send(MEMBER, id, message("질문 " + index)).andExpect(status().isCreated());
        }
        var messageIds = jdbc.queryForList(
                "SELECT id FROM feedback_messages WHERE thread_id = ? ORDER BY id DESC", Long.class, id);
        assertThat(messageIds).hasSize(5);
        assertThat(collect(THREADS + "/" + id + "/messages")).containsExactlyElementsOf(messageIds);

        for (String url : List.of(THREADS, THREADS + "/" + id + "/messages")) {
            assertError(as(MEMBER, get(url).param("cursor", "!")), 400, "INVALID_INPUT");
            assertError(as(MEMBER, get(url).param("size", "0")), 400, "INVALID_INPUT");
            assertError(as(MEMBER, get(url).param("size", "51")), 400, "INVALID_INPUT");
        }
    }

    @Test
    void sharedAnalysisIsVisibleOnlyToTheAssignedTrainer() throws Exception {
        long analysisId = createAnalysis(MEMBER);
        String url = PREFIX + "/analyses/" + analysisId;
        assertError(as(TRAINER, get(url)), 404, "NOT_FOUND");

        long id = body(create(MEMBER, request(TRAINER, "봐주세요.").put("analysisId", analysisId))
                .andExpect(status().isCreated())).get("thread").get("id").asLong();

        visibleTo(TRAINER, url, analysisId);
        visibleTo(MEMBER, url, analysisId);
        assertError(as(OTHER_TRAINER, get(url)), 404, "NOT_FOUND");
        assertError(as(OTHER_MEMBER, get(url)), 404, "NOT_FOUND");
        act(TRAINER, id, "accept").andExpect(status().isOk());
        visibleTo(TRAINER, url, analysisId);
        send(TRAINER, id, message("답변")).andExpect(status().isCreated());
        visibleTo(TRAINER, url, analysisId);
        act(MEMBER, id, "close").andExpect(status().isOk());
        visibleTo(TRAINER, url, analysisId);

        for (String action : List.of("decline", "cancel")) {
            cleanChat();
            long other = createAnalysis(MEMBER);
            long thread = body(create(MEMBER, request(TRAINER, "봐주세요.").put("analysisId", other)))
                    .get("thread").get("id").asLong();
            act(action.equals("cancel") ? MEMBER : TRAINER, thread, action).andExpect(status().isOk());
            assertError(as(TRAINER, get(PREFIX + "/analyses/" + other)), 404, "NOT_FOUND");
        }
    }

    private void visibleTo(String email, String url, long analysisId) throws Exception {
        as(email, get(url)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(analysisId));
    }

    private void limit(int limit) {
        jdbc.update("UPDATE trainer_profiles SET feedback_answer_limit = ?", limit);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private void invalid(String email, long threadId, ObjectNode body, String field) throws Exception {
        assertError(send(email, threadId, body), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[*].field", contains(field)));
    }

    private static ObjectNode target(ObjectNode body, Long videoId, Integer timeMs) {
        body.putObject("target").put("videoId", videoId).put("timeMs", timeMs);
        return body;
    }

    private void assertIds(String email, String state, long... expected) throws Exception {
        var request = get(THREADS);
        if (state != null) {
            request.param("state", state);
        }
        var actual = new ArrayList<Long>();
        body(as(email, request).andExpect(status().isOk())).get("items")
                .forEach(item -> actual.add(item.get("id").asLong()));
        assertThat(actual).containsExactlyElementsOf(Arrays.stream(expected).boxed().toList());
    }

    /** 2개씩 끝까지 읽은 ID. */
    private List<Long> collect(String url) throws Exception {
        var ids = new ArrayList<Long>();
        String cursor = null;
        do {
            var request = get(url).param("size", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            JsonNode page = body(as(MEMBER, request).andExpect(status().isOk()));
            assertThat(page.get("items").size()).isBetween(1, 2);
            page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        return ids;
    }
}
