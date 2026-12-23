package com.samgim.audit;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** docs/api/06-trainer-profile.md, 07-review.md */
class ProfileReviewAuditTest extends AuditSupport {
    @Test
    void answerLimitOneAndFiveHundredCharacterBioAreAccepted() throws Exception {
        saveProfile(TRAINER, profile().put("feedbackAnswerLimit", 1).put("bio", "가".repeat(500)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedbackAnswerLimit").value(1));
    }

    @Test
    void jpegPhotoIsServedAsJpeg() throws Exception {
        var response = body(upload(image("jpg")).andExpect(status().isOk()));
        String url = response.get("photoUrl").asString();

        assertThat(url).endsWith(".jpg");
        perform(get(url.substring(url.indexOf(PREFIX))))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg"));
    }

    @Test
    void concurrentPhotoUploadsLeaveOneReachablePhoto() throws Exception {
        byte[] png = image("png");
        for (int round = 0; round < 5; round++) {
            var first = new AtomicReference<ResultActions>();
            var second = new AtomicReference<ResultActions>();

            var results = race(() -> {
                first.set(upload(png));
                return first.get();
            }, () -> {
                second.set(upload(png));
                return second.get();
            });

            assertThat(results).containsExactly("200", "200");
            String current = body(api(TRAINER, get(PREFIX + "/trainers/me"))).get("photoUrl").asString();
            for (var response : List.of(first.get(), second.get())) {
                String url = body(response).get("photoUrl").asString();
                perform(get(url.substring(url.indexOf(PREFIX))))
                        .andExpect(status().is(url.equals(current) ? 200 : 404));
            }
        }
    }

    @Test
    void concurrentProfileSavesBothSucceedWithoutMixingSpecialties() throws Exception {
        for (int round = 0; round < 5; round++) {
            var first = profile();
            first.putArray("specialties").add("DEADLIFT").add("BENCH_PRESS");

            var results = race(() -> saveProfile(TRAINER, first), () -> saveProfile(TRAINER, profile()));

            assertThat(results).containsExactly("200", "200");
            var saved = body(api(TRAINER, get(PREFIX + "/trainers/me"))).get("specialties").toString();
            assertThat(saved).isIn("[\"SQUAT\"]", "[\"DEADLIFT\",\"BENCH_PRESS\"]");
        }
        // 다른 테스트가 데모 전문 종목을 쓴다.
        var original = profile();
        original.putArray("specialties").add("SQUAT").add("DEADLIFT");
        original.put("bio", "파워리프팅 지도 8년");
        saveProfile(TRAINER, original).andExpect(status().isOk());
    }

    @Test
    void reviewCanBeWrittenWhateverTheCloseReason() throws Exception {
        long id = acceptedThread();
        send(TRAINER, id, message("답변")).andExpect(status().isCreated());
        threadAction(TRAINER, id, "close-request").andExpect(status().isOk());
        threadAction(MEMBER, id, "close-request/accept").andExpect(status().isOk());

        api(MEMBER, json(put(THREADS + "/{id}/review", id), "{\"rating\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closeReason").value("MEMBER_AGREED"))
                .andExpect(jsonPath("$.review.rating").value(1));
    }

    private ResultActions upload(byte[] bytes) throws Exception {
        return api(TRAINER, multipart(HttpMethod.PUT, PREFIX + "/trainers/me/photo")
                .file(new MockMultipartFile("file", "photo", null, bytes)));
    }

    private static byte[] image(String format) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }
}
