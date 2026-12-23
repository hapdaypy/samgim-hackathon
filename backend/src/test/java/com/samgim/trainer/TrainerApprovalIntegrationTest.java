package com.samgim.trainer;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.samgim.support.RealtimeClient;
import com.samgim.support.RealtimeTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TrainerApprovalIntegrationTest extends RealtimeTestSupport {
    private static final String TRAINERS = PREFIX + "/trainers";
    private static final String MINE = TRAINERS + "/me";
    private static final String STATUS = "TRAINER_STATUS_CHANGED";
    private static final String PROFILE = """
            {"bio":"소개","certification":null,"specialties":["SQUAT"],"callPrice":18000,"feedbackPrice":12000,
             "feedbackAnswerLimit":5}
            """;

    @Autowired ApplicationEventPublisher events;

    @Test
    void onlyTheOwnProfileShowsApprovalAndApplicationCode() throws Exception {
        String trainer = createTrainer(ApprovalStatus.PENDING);
        var mine = body(as(trainer, get(MINE)).andExpect(status().isOk()));
        assertThat(mine.get("approvalStatus").asString()).isEqualTo("PENDING");
        assertThat(mine.get("rejectionReason").isNull()).isTrue();
        assertThat(mine.get("applicationCode").asString()).matches("[A-Z2-9]{10}");

        setApproval(trainer, ApprovalStatus.REJECTED);
        as(trainer, json(put(MINE), PROFILE)).andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("서류 확인 필요"))
                .andExpect(jsonPath("$.applicationCode").value(mine.get("applicationCode").asString()));

        setApproval(trainer, ApprovalStatus.APPROVED);
        var detail = body(as(createMember(), get(TRAINERS + "/{id}", userId(trainer))).andExpect(status().isOk()));
        assertThat(detail.propertyNames())
                .doesNotContain("approvalStatus", "rejectionReason", "applicationCode");
    }

    @Test
    void unapprovedAndSuspendedTrainersAreHiddenUntilTheyQualify() throws Exception {
        String member = createMember();
        String pending = createTrainer(ApprovalStatus.PENDING);
        String rejected = createTrainer(ApprovalStatus.REJECTED);
        String suspended = createTrainer();
        String forever = createTrainer();
        String visible = createTrainer();
        List<String> hidden = List.of(pending, rejected, suspended, forever);
        suspend(suspended, Instant.now().plus(Duration.ofDays(7)));
        suspend(forever, null);
        // AVAILABLE과 BUSY 거르기에도 걸릴 수 있게 만든다.
        for (String trainer : List.of(pending, rejected, visible)) {
            connect(trainer);
            jdbc.update("UPDATE trainer_profiles SET is_available = true WHERE user_id = ?", userId(trainer));
        }

        assertThat(listedIds(member, null)).contains(userId(visible))
                .doesNotContainAnyElementsOf(hidden.stream().map(this::userId).toList());
        assertThat(listedIds(member, "AVAILABLE")).contains(userId(visible))
                .doesNotContain(userId(pending), userId(rejected));
        assertThat(listedIds(member, "OFFLINE"))
                .doesNotContainAnyElementsOf(hidden.stream().map(this::userId).toList());
        for (String trainer : hidden) {
            assertError(as(member, get(TRAINERS + "/{id}", userId(trainer))), 404, "NOT_FOUND");
        }
        for (String trainer : List.of(pending, visible)) {
            jdbc.update("""
                    INSERT INTO call_requests (member_id, trainer_id, mode, status, requested_at, expires_at,
                                               ready_at, ready_expires_at)
                    VALUES (?, ?, 'DIRECT', 'TRAINER_READY', now(), now() + interval '1 day', now(),
                            now() + interval '1 day')
                    """, userId(createMember()), userId(trainer));
        }
        assertThat(listedIds(member, "BUSY")).contains(userId(visible)).doesNotContain(userId(pending));

        suspend(suspended, Instant.now().minusSeconds(1));
        assertThat(listedIds(member, "OFFLINE")).contains(userId(suspended));
        as(member, get(TRAINERS + "/{id}", userId(suspended))).andExpect(status().isOk());
    }

    @Test
    void unapprovedTrainersCannotBeRequested() throws Exception {
        String member = createMember();
        String suspended = createTrainer();
        suspend(suspended, null);
        var unavailable = List.of(createTrainer(ApprovalStatus.PENDING), createTrainer(ApprovalStatus.REJECTED),
                suspended);
        freePrices();
        for (String trainer : unavailable) {
            long trainerId = userId(trainer);
            var thread = mapper.createObjectNode().put("trainerId", trainerId)
                    .put("clientMessageId", UUID.randomUUID().toString()).put("text", "안녕하세요");
            assertError(as(member, json(post(PREFIX + "/feedback-threads"), withCredits(thread).toString())), 404,
                    "NOT_FOUND");
            var call = mapper.createObjectNode().put("mode", "DIRECT").put("trainerId", trainerId);
            assertError(as(member, json(post(PREFIX + "/call-requests"), callBody(call.toString()))), 404,
                    "NOT_FOUND");
        }
    }

    @Test
    void attachedAnalysesAreHiddenWhileTheTrainerIsNotApproved() throws Exception {
        String member = createMember();
        String inThread = createTrainer();
        String inCall = createTrainer();
        freePrices();
        long analysis = createAnalysis(member);
        var thread = mapper.createObjectNode().put("trainerId", userId(inThread))
                .put("clientMessageId", UUID.randomUUID().toString()).put("analysisId", analysis);
        as(member, json(post(PREFIX + "/feedback-threads"), withCredits(thread).toString()))
                .andExpect(status().isCreated());
        var call = mapper.createObjectNode().put("mode", "DIRECT").put("trainerId", userId(inCall))
                .put("analysisId", analysis);
        as(member, json(post(PREFIX + "/call-requests"), callBody(call.toString())))
                .andExpect(status().isCreated());

        for (String trainer : List.of(inThread, inCall)) {
            var path = get(PREFIX + "/analyses/{id}", analysis);
            as(trainer, path).andExpect(status().isOk());
            for (var approval : List.of(ApprovalStatus.REJECTED, ApprovalStatus.PENDING)) {
                setApproval(trainer, approval);
                assertError(as(trainer, get(PREFIX + "/analyses/{id}", analysis)), 404, "NOT_FOUND");
            }
            setApproval(trainer, ApprovalStatus.APPROVED);
            as(trainer, get(PREFIX + "/analyses/{id}", analysis)).andExpect(status().isOk());
        }
    }

    @Test
    void autoMatchingSkipsUnapprovedAndSuspendedTrainers() throws Exception {
        String member = createMember();
        String pending = createTrainer(ApprovalStatus.PENDING);
        String suspended = createTrainer();
        String approved = createTrainer();
        for (String trainer : List.of(pending, suspended, approved)) {
            connect(trainer);
            jdbc.update("UPDATE trainer_profiles SET is_available = true WHERE user_id = ?", userId(trainer));
        }
        freePrices();
        // 연결한 뒤에 정지해야 후보 조건만 확인된다.
        suspend(suspended, null);

        var created = body(as(member, json(post(PREFIX + "/call-requests"), callBody("{\"mode\":\"AUTO\"}")))
                .andExpect(status().isCreated()));
        assertAssignedOnlyTo(member, created.get("id").asLong(), approved);

        // 기한이 지난 정지는 저장된 상태가 SUSPENDED여도 후보에 든다. 정지된 쪽의 ID가 더 작다.
        suspend(suspended, Instant.now().minusSeconds(1));
        var again = body(as(member, json(post(PREFIX + "/call-requests"), callBody("{\"mode\":\"AUTO\"}")))
                .andExpect(status().isCreated()));
        assertAssignedOnlyTo(member, again.get("id").asLong(), suspended);
    }

    private void assertAssignedOnlyTo(String member, long requestId, String trainer) throws Exception {
        try {
            assertThat(jdbc.queryForList("SELECT trainer_id FROM call_assignments WHERE call_request_id = ?",
                    Long.class, requestId)).containsExactly(userId(trainer));
        } finally {
            as(member, post(PREFIX + "/call-requests/{id}/cancel", requestId)).andExpect(status().isOk());
        }
    }

    @Test
    void statusIsNotBroadcastForUnapprovedTrainers() {
        String member = createMember();
        String trainer = createTrainer(ApprovalStatus.PENDING);
        long id = userId(trainer);
        var client = connect(member);
        connect(trainer);
        events.publishEvent(new TrainerStatusTrigger(id));
        assertNothingSent(client, member, STATUS);

        setApproval(trainer, ApprovalStatus.APPROVED);
        jdbc.update("UPDATE trainer_profiles SET is_available = true WHERE user_id = ?", id);
        events.publishEvent(new TrainerStatusTrigger(id));
        awaitStatus(client, id, "AVAILABLE");

        // 보이던 트레이너가 빠지면 OFFLINE을 한 번만 알린다.
        setApproval(trainer, ApprovalStatus.REJECTED);
        events.publishEvent(new TrainerStatusTrigger(id));
        awaitStatus(client, id, "OFFLINE");
        events.publishEvent(new TrainerStatusTrigger(id));
        assertNothingSent(client, member, STATUS);
    }

    @Test
    void unapprovedTrainersCannotChangeAvailability() throws Exception {
        for (var approval : List.of(ApprovalStatus.PENDING, ApprovalStatus.REJECTED)) {
            String trainer = createTrainer(approval);
            for (boolean available : new boolean[] {true, false}) {
                assertError(as(trainer, json(put(MINE + "/availability"), "{\"available\":" + available + "}")),
                        409, "TRAINER_NOT_APPROVED");
            }
        }
    }

    @Test
    void unapprovedTrainersCanLogInAndEditProfileAndPhoto() throws Exception {
        String trainer = createTrainer(ApprovalStatus.PENDING);
        var login = mapper.createObjectNode().put("email", trainer).put("password", PASSWORD).put("role", "TRAINER");
        perform(json(post(PREFIX + "/auth/login"), login.toString())).andExpect(status().isOk());
        as(trainer, json(put(MINE), PROFILE)).andExpect(status().isOk()).andExpect(jsonPath("$.bio").value("소개"));

        var image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", image);
        var upload = multipart(HttpMethod.PUT, MINE + "/photo")
                .file(new MockMultipartFile("file", "me.png", "image/png", image.toByteArray()));
        as(trainer, upload).andExpect(status().isOk()).andExpect(jsonPath("$.photoUrl").isNotEmpty());
    }

    private List<Long> listedIds(String member, String callStatus) throws Exception {
        var ids = new ArrayList<Long>();
        String cursor = null;
        do {
            var request = get(TRAINERS).param("size", "50");
            if (callStatus != null) {
                request.param("callStatus", callStatus);
            }
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(as(member, request).andExpect(status().isOk()));
            page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        return ids;
    }

    private long createAnalysis(String member) throws Exception {
        try (InputStream example = getClass().getResourceAsStream("/analysis/squat-request.json")) {
            var request = json(post(PREFIX + "/analyses"),
                    new String(example.readAllBytes(), StandardCharsets.UTF_8));
            return body(as(member, request).andExpect(status().isCreated())).get("id").asLong();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void awaitStatus(RealtimeClient client, long trainerId, String callStatus) {
        client.await(STATUS, (JsonNode data) -> data.get("trainerId").asLong() == trainerId
                && callStatus.equals(data.get("callStatus").asString()));
    }
}
