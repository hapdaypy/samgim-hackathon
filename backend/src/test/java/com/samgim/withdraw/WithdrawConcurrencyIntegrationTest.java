package com.samgim.withdraw;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** 탈퇴와 다른 쓰기가 겹치는 경우. */
class WithdrawConcurrencyIntegrationTest extends WithdrawTestSupport {
    private CompletableFuture<Integer> send(Supplier<AbstractMockHttpServletRequestBuilder<?>> request) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return perform(request.get()).andReturn().getResponse().getStatus();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    private static int join(CompletableFuture<Integer> response) {
        return response.orTimeout(30, TimeUnit.SECONDS).join();
    }

    /** 두 요청을 함께 출발시킨다. */
    private List<Integer> together(Supplier<AbstractMockHttpServletRequestBuilder<?>> first,
                                   Supplier<AbstractMockHttpServletRequestBuilder<?>> second) {
        var start = new CountDownLatch(1);
        var responses = Stream.of(first, second).map(request -> send(() -> {
            try {
                start.await();
            } catch (InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
            return request.get();
        })).toList();
        start.countDown();
        return responses.stream().map(WithdrawConcurrencyIntegrationTest::join).toList();
    }

    private void awaitLockWaiters(int count) {
        await().atMost(TIMEOUT).until(() -> number("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock'
                """) >= count);
    }

    private static long mediaFiles() throws IOException {
        long total = 0;
        for (String folder : List.of("videos", "photos")) {
            try (var files = Files.list(MEDIA.resolve(folder))) {
                total += files.count();
            }
        }
        return total;
    }

    private AbstractMockHttpServletRequestBuilder<?> write(String kind, String token, long trainerId, long threadId)
            throws IOException {
        var image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", image);
        String analysis = new ClassPathResource("analysis/squat-request.json").getContentAsString(StandardCharsets.UTF_8);
        AbstractMockHttpServletRequestBuilder<?> request = switch (kind) {
            case "MESSAGE" -> json(post(PREFIX + "/feedback-threads/{id}/messages", threadId), message());
            case "VIDEO" -> videoUpload();
            case "PHOTO" -> multipart(HttpMethod.PUT, PREFIX + "/trainers/me/photo")
                    .file(new MockMultipartFile("file", "me.png", "image/png", image.toByteArray()));
            case "CALL_REQUEST" -> json(post(PREFIX + "/call-requests"), directBody(trainerId));
            default -> json(post(PREFIX + "/analyses"), analysis);
        };
        request.header("Authorization", "Bearer " + token);
        return request;
    }

    /** 인증을 통과한 쓰기가 탈퇴 뒤에 저장하려는 순서를 만든다. */
    @ParameterizedTest
    @ValueSource(strings = {"MESSAGE", "VIDEO", "PHOTO", "CALL_REQUEST", "ANALYSIS"})
    void writeThatArrivesAfterWithdrawalLeavesNothing(String kind) throws Exception {
        String trainer = trainer();
        String member = member();
        long threadId = thread(member, trainer);
        String writer = kind.equals("PHOTO") ? trainer : member;
        long writerId = userId(writer);
        long trainerId = userId(trainer);
        String writeToken = accessToken(writer);
        String withdrawToken = accessToken(writer);
        long files = mediaFiles();
        var write = write(kind, writeToken, trainerId, threadId);

        var responses = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", writerId);
            var withdrawal = send(() -> bearer(json(post(WITHDRAW), WITH_PASSWORD), withdrawToken));
            awaitLockWaiters(1);
            var writing = send(() -> write);
            awaitLockWaiters(2);
            return List.of(withdrawal, writing);
        });

        assertThat(join(responses.get(0))).isEqualTo(204);
        assertThat(join(responses.get(1))).isIn(401, 404);
        assertNoRowsFor(writerId);
        runCleanup();
        assertThat(mediaFiles()).isEqualTo(files);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MESSAGE", "VIDEO", "PHOTO", "CALL_REQUEST", "ANALYSIS"})
    void racingWritesNeverFailWithServerErrors(String kind) throws Exception {
        for (int i = 0; i < 4; i++) {
            String trainer = trainer();
            String member = member();
            long threadId = thread(member, trainer);
            String writer = kind.equals("PHOTO") ? trainer : member;
            long writerId = userId(writer);
            var write = write(kind, accessToken(writer), userId(trainer), threadId);
            String withdrawToken = accessToken(writer);
            long files = mediaFiles();

            var statuses = together(() -> bearer(json(post(WITHDRAW), WITH_PASSWORD), withdrawToken), () -> write);

            assertThat(statuses.get(0)).isEqualTo(204);
            assertThat(statuses.get(1)).isIn(200, 201, 401, 404);
            assertNoRowsFor(writerId);
            runCleanup();
            assertThat(mediaFiles()).isEqualTo(files);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"MESSAGE", "CALL_REQUEST"})
    void membersWritesRacingTheTrainersWithdrawal(String kind) throws Exception {
        for (int i = 0; i < 4; i++) {
            String trainer = trainer();
            String member = member();
            long threadId = thread(member, trainer);
            long trainerId = userId(trainer);
            var write = write(kind, accessToken(member), trainerId, threadId);
            String withdrawToken = accessToken(trainer);

            var statuses = together(() -> bearer(json(post(WITHDRAW), WITH_PASSWORD), withdrawToken), () -> write);

            assertThat(statuses.get(0)).isEqualTo(204);
            assertThat(statuses.get(1)).isIn(200, 201, 404);
            assertNoRowsFor(trainerId);
            assertThat(balance(member)).isEqualTo(WALLET);
        }
    }

    @RepeatedTest(4)
    void withdrawingTwiceAtOnce() throws Exception {
        String member = member();
        String first = accessToken(member);
        String second = accessToken(member);
        var statuses = together(() -> bearer(json(post(WITHDRAW), WITH_PASSWORD), first),
                () -> bearer(json(post(WITHDRAW), WITH_PASSWORD), second));
        assertThat(statuses).containsExactlyInAnyOrder(204, 401);
    }

    @RepeatedTest(4)
    void memberAndTrainerWithdrawingAtOnce() throws Exception {
        String trainer = trainer();
        String member = member();
        answer(trainer, thread(member, trainer));
        call(member, trainer);
        long memberId = userId(member);
        long trainerId = userId(trainer);
        String memberToken = accessToken(member);
        String trainerToken = accessToken(trainer);

        var statuses = together(() -> bearer(json(post(WITHDRAW), WITH_PASSWORD), memberToken),
                () -> bearer(json(post(WITHDRAW), WITH_PASSWORD), trainerToken));

        assertThat(statuses).containsExactly(204, 204);
        assertNoRowsFor(memberId);
        assertNoRowsFor(trainerId);
        assertThat(number("SELECT count(*) FROM credit_entries")).isZero();
    }

    @RepeatedTest(6)
    void callReviewRacingWithdrawal() throws Exception {
        String trainer = trainer();
        String member = member();
        long callId = call(member, trainer);
        endCall(member, callId);
        jdbc.update("UPDATE calls SET connected_at = created_at, status = 'ENDED' WHERE id = ?", callId);
        String memberToken = accessToken(member);
        String trainerToken = accessToken(trainer);

        var statuses = together(
                () -> bearer(json(put(PREFIX + "/calls/{id}/review", callId), "{\"rating\": 5}"), memberToken),
                () -> bearer(json(post(WITHDRAW), WITH_PASSWORD), trainerToken));

        assertThat(statuses.get(0)).isIn(200, 201, 404);
        assertThat(statuses.get(1)).isEqualTo(204);
        assertThat(number("SELECT count(*) FROM reviews")).isZero();
    }
}
