package com.samgim.trainer;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import com.samgim.media.MediaStorage;
import com.samgim.realtime.Connections;
import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TrainerProfileIntegrationTest extends ApiTestSupport {
    private static final String TRAINERS = PREFIX + "/trainers";
    private static final String MINE = TRAINERS + "/me";
    private static final String PHOTO = MINE + "/photo";
    private static final String MEMBER = "member1@example.com";
    private static final String TRAINER = "trainer2@example.com";
    private static final String PHOTO_URL = "http://localhost:8080/api/v1/media/photos/";
    private static final String PROFILE = """
            {"bio":"  파워리프팅 지도 8년  ","certification":"생활스포츠지도사 2급",
             "specialties":["DEADLIFT","SQUAT"],"callPrice":18000,"feedbackPrice":12000,"feedbackAnswerLimit":5}
            """;

    @Autowired MediaStorage storage;
    @Autowired TransactionTemplate transaction;
    @MockitoBean Connections connections;

    @BeforeEach
    void reset() {
        jdbc.update("""
                UPDATE trainer_profiles SET photo_key = NULL, certification = NULL, call_price = NULL,
                    feedback_price = NULL, feedback_answer_limit = 3
                """);
        restore("trainer1@example.com", "파워리프팅 지도 8년", true, "SQUAT", "DEADLIFT");
        restore(TRAINER, "벤치프레스 자세 교정", false, "BENCH_PRESS");
        restore("trainer3@example.com", null, true, "SQUAT", "BENCH_PRESS");
        when(connections.onlineUserIds()).thenReturn(Set.of(
                userId("trainer1@example.com"), userId(TRAINER), userId("trainer3@example.com")));
    }

    @Test
    void savedProfileAppearsInListAndDetail() throws Exception {
        long id = userId(TRAINER);
        var expected = (ObjectNode) mapper.readTree("""
                {"id":%d,"name":"최코치","photoUrl":null,"bio":"파워리프팅 지도 8년",
                 "certification":"생활스포츠지도사 2급","specialties":["SQUAT","DEADLIFT"],"callStatus":"OFFLINE",
                 "callPrice":18000,"callMinutes":15,"feedbackPrice":12000,"feedbackAnswerLimit":5}
                """.formatted(id));
        var mine = expected.deepCopy().put("available", false)
                .put("approvalStatus", "APPROVED")
                .putNull("rejectionReason")
                .put("applicationCode", jdbc.queryForObject(
                        "SELECT application_code FROM trainer_profiles WHERE user_id = ?", String.class, id));

        var saved = body(as(TRAINER, save(PROFILE)).andExpect(status().isOk()));
        assertThat(saved).isEqualTo(mine);
        assertThat(new ArrayList<>(saved.propertyNames())).containsExactlyElementsOf(mine.propertyNames());
        assertThat(body(as(TRAINER, get(MINE)).andExpect(status().isOk()))).isEqualTo(mine);

        var detail = body(as(MEMBER, get(TRAINERS + "/{id}", id)).andExpect(status().isOk()));
        assertThat(detail).isEqualTo(expected);
        assertThat(new ArrayList<>(detail.propertyNames())).containsExactlyElementsOf(expected.propertyNames());
        var list = body(as(MEMBER, get(TRAINERS)).andExpect(status().isOk())).get("items");
        assertThat(list.get(1)).isEqualTo(expected);
    }

    @Test
    void rejectsInvalidProfileFields() throws Exception {
        var before = body(as(TRAINER, get(MINE)));
        for (String price : List.of("-1", "1", "999", "1000001")) {
            rejected("callPrice", price, "callPrice", "가격은 0원(무료) 또는 1,000원 이상 1,000,000원 이하여야 합니다.");
            rejected("feedbackPrice", price, "feedbackPrice", "가격은 0원(무료) 또는 1,000원 이상 1,000,000원 이하여야 합니다.");
        }
        for (String limit : List.of("0", "21", "null")) {
            rejected("feedbackAnswerLimit", limit, "feedbackAnswerLimit", "답변 횟수는 1~20회여야 합니다.");
        }
        for (String bio : List.of("null", "\"   \"", quoted("가".repeat(501)), "\"a\\u0000b\"")) {
            rejected("bio", bio, "bio", "소개는 1~500자로 입력해 주세요.");
        }
        for (String certification : List.of(quoted("가".repeat(61)), "\"\\u0000\"")) {
            rejected("certification", certification, "certification", "자격은 60자 이하로 입력해 주세요.");
        }
        for (String specialties : List.of("null", "[]", "[\"SQUAT\",\"SQUAT\"]", "[\"SQUAT\",null]")) {
            rejected("specialties", specialties, "specialties", "전문 종목을 1개 이상, 중복 없이 선택해 주세요.");
        }
        for (String field : List.of("callPrice", "feedbackPrice", "feedbackAnswerLimit")) {
            for (String value : List.of("\"18000\"", "18000.0", "1000.5", "true", "99999999999")) {
                assertError(as(TRAINER, save(with(field, value))), 400, "INVALID_INPUT");
            }
        }
        assertError(as(TRAINER, save(with("bio", "71"))), 400, "INVALID_INPUT");
        assertError(as(TRAINER, save(with("certification", "true"))), 400, "INVALID_INPUT");
        assertError(as(TRAINER, save(with("specialties", "[\"RUN\"]"))), 400, "INVALID_INPUT");
        assertError(as(TRAINER, save("{}")), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[*].field",
                        containsInAnyOrder("bio", "specialties", "feedbackAnswerLimit")));
        assertThat(body(as(TRAINER, get(MINE)))).isEqualTo(before);

        // 글자 수는 코드 포인트로 센다.
        as(TRAINER, save(with("bio", quoted("😀".repeat(500))))).andExpect(status().isOk());
        as(TRAINER, save(with("certification", quoted("😀".repeat(60))))).andExpect(status().isOk());
    }

    @Test
    void acceptsNullPricesAndBlankCertification() throws Exception {
        as(TRAINER, save(PROFILE)).andExpect(status().isOk());

        as(TRAINER, save("""
                {"bio":"소개","certification":"   ","specialties":["SQUAT"],
                 "callPrice":null,"feedbackAnswerLimit":20}
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.certification").value(nullValue()))
                .andExpect(jsonPath("$.callPrice").value(nullValue()))
                .andExpect(jsonPath("$.feedbackPrice").value(nullValue()))
                .andExpect(jsonPath("$.specialties", contains("SQUAT")))
                .andExpect(jsonPath("$.feedbackAnswerLimit").value(20));
        as(TRAINER, save(with("certification", "\"\""))).andExpect(jsonPath("$.certification").value(nullValue()));
        for (String price : List.of("0", "1000", "1050", "1000000")) {
            for (String field : List.of("callPrice", "feedbackPrice")) {
                as(TRAINER, save(with(field, price)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$." + field).value(Integer.parseInt(price)));
            }
        }
        as(TRAINER, save(with("callPrice", "1000"))).andExpect(jsonPath("$.callPrice").value(1000));
        as(TRAINER, save(with("callPrice", "1000000"))).andExpect(jsonPath("$.callPrice").value(1000000));
    }

    @Test
    void filtersByMaxCallPriceAndSkipsUnpriced() throws Exception {
        as(TRAINER, save(PROFILE)).andExpect(status().isOk());
        as("trainer1@example.com", save(with("callPrice", "30000"))).andExpect(status().isOk());

        as(MEMBER, get(TRAINERS).param("maxCallPrice", "18000"))
                .andExpect(jsonPath("$.items[*].id", contains((int) userId(TRAINER))));
        as(MEMBER, get(TRAINERS).param("maxCallPrice", "1000000"))
                .andExpect(jsonPath("$.items.length()").value(2));
        as(MEMBER, get(TRAINERS).param("maxCallPrice", "17999"))
                .andExpect(content().json("{\"items\":[],\"nextCursor\":null}"));
        as(MEMBER, get(TRAINERS).param("maxCallPrice", "30000").param("callStatus", "AVAILABLE"))
                .andExpect(jsonPath("$.items[*].id", contains((int) userId("trainer1@example.com"))));
        // 0이면 무료만 나온다. 가격을 정하지 않은 trainer3은 빠진다.
        as(MEMBER, get(TRAINERS).param("maxCallPrice", "0"))
                .andExpect(content().json("{\"items\":[],\"nextCursor\":null}"));
        as("trainer1@example.com", save(with("callPrice", "0"))).andExpect(status().isOk());
        as(MEMBER, get(TRAINERS).param("maxCallPrice", "0"))
                .andExpect(jsonPath("$.items[*].id", contains((int) userId("trainer1@example.com"))));
        as(MEMBER, get(TRAINERS).param("maxCallPrice", "18000"))
                .andExpect(jsonPath("$.items[*].id",
                        contains((int) userId("trainer1@example.com"), (int) userId(TRAINER))));
        for (String status : List.of("AVAILABLE", "BUSY", "OFFLINE")) {
            assertError(as(MEMBER, get(TRAINERS).param("maxCallPrice", "-1").param("callStatus", status)),
                    400, "INVALID_INPUT")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("maxCallPrice"))
                    .andExpect(jsonPath("$.fieldErrors[0].message").value("가격은 0 이상이어야 합니다."));
        }
        assertError(as(MEMBER, get(TRAINERS).param("maxCallPrice", "-1")), 400, "INVALID_INPUT");
        assertError(as(MEMBER, get(TRAINERS).param("maxCallPrice", "abc")), 400, "INVALID_INPUT");
    }

    @Test
    void membersCannotUseMyProfile() throws Exception {
        assertError(as(MEMBER, get(MINE)), 403, "FORBIDDEN");
        assertError(as(MEMBER, save(PROFILE)), 403, "FORBIDDEN");
        assertError(as(MEMBER, upload(png())), 403, "FORBIDDEN");
        assertError(as(MEMBER, delete(PHOTO)), 403, "FORBIDDEN");
    }

    @Test
    void profileUpdateKeepsAvailabilityAndPhoto() throws Exception {
        String url = uploadPhoto(png());
        as(TRAINER, json(put(MINE + "/availability"), "{\"available\":true}")).andExpect(status().isOk());

        as(TRAINER, save(PROFILE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoUrl").value(url))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.callStatus").value("AVAILABLE"));
        as(TRAINER, get(MINE))
                .andExpect(jsonPath("$.photoUrl").value(url))
                .andExpect(jsonPath("$.available").value(true));
    }

    @Test
    void photoIsPublicAndGetsANewUrlOnEveryChange() throws Exception {
        String first = uploadPhoto(png());
        assertThat(first).matches("\\Q" + PHOTO_URL + "\\E[0-9a-f]{32}\\.png");
        perform(get(path(first)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=31536000, immutable"));
        as(MEMBER, get(TRAINERS + "/{id}", userId(TRAINER))).andExpect(jsonPath("$.photoUrl").value(first));

        String second = uploadPhoto(png());
        assertThat(second).isNotEqualTo(first);
        assertError(perform(get(path(first))), 404, "NOT_FOUND");
        assertThat(storage.findPhoto(key(first))).isEmpty();
        perform(get(path(second))).andExpect(status().isOk());
        assertThat(storage.findPhoto(key(second))).isPresent();
    }

    @Test
    void rejectsDisguisedAndOversizedPhotos() throws Exception {
        assertError(as(TRAINER, upload("그림이 아닌 글".getBytes())), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("file"));
        assertError(as(TRAINER, upload(new byte[0])), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("file"));
        assertError(as(TRAINER, upload(new byte[5 * 1024 * 1024 + 1])), 413, "FILE_TOO_LARGE")
                .andExpect(jsonPath("$.message").value("사진은 5MB 이하여야 합니다."));
        // 정확히 5MB는 용량 검사를 통과하고 형식 검사에서 걸린다.
        assertError(as(TRAINER, upload(new byte[5 * 1024 * 1024])), 400, "INVALID_INPUT");
        assertError(as(TRAINER, multipart(HttpMethod.PUT, PHOTO)), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("file"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("필수 항목입니다."));
        assertError(as(TRAINER, json(put(PHOTO), "{}")), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors").isEmpty());
        as(TRAINER, get(MINE)).andExpect(jsonPath("$.photoUrl").value(nullValue()));
    }

    @Test
    void deletingPhotoIsIdempotent() throws Exception {
        String url = uploadPhoto(png());

        as(TRAINER, delete(PHOTO)).andExpect(status().isNoContent());
        as(TRAINER, delete(PHOTO)).andExpect(status().isNoContent());

        as(TRAINER, get(MINE)).andExpect(jsonPath("$.photoUrl").value(nullValue()));
        assertError(perform(get(path(url))), 404, "NOT_FOUND");
        assertThat(storage.findPhoto(key(url))).isEmpty();
    }

    @Test
    void unknownOrUnsafePhotoKeysReturn404() throws Exception {
        String key = "0123456789abcdef0123456789abcdef";
        for (String unsafe : List.of(key + ".jpg", key + ".gif", key.toUpperCase() + ".jpg", "application.yml",
                key.substring(1) + ".png")) {
            assertError(perform(get(PREFIX + "/media/photos/{key}", unsafe)), 404, "NOT_FOUND");
        }
        assertThat(storage.findPhoto("../photos/" + key + ".jpg")).isEmpty();
        assertThat(storage.findPhoto("..")).isEmpty();
    }

    @Test
    void concurrentChangesDoNotOverwriteEachOther() throws Exception {
        long id = userId(TRAINER);
        whileRowIsChanged("is_available = true", () -> as(TRAINER, save(PROFILE)));
        as(TRAINER, get(MINE))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.callPrice").value(18000));

        whileRowIsChanged("call_price = 2000", () -> as(TRAINER, upload(png())));
        as(TRAINER, get(MINE))
                .andExpect(jsonPath("$.callPrice").value(2000))
                .andExpect(jsonPath("$.photoUrl", startsWith(PHOTO_URL)));

        whileRowIsChanged("certification = '새 자격'",
                () -> as(TRAINER, json(put(MINE + "/availability"), "{\"available\":false}")));
        whileRowIsChanged("feedback_price = 3000", () -> as(TRAINER, delete(PHOTO)));
        as(MEMBER, get(TRAINERS + "/{id}", id))
                .andExpect(jsonPath("$.certification").value("새 자격"))
                .andExpect(jsonPath("$.feedbackPrice").value(3000))
                .andExpect(jsonPath("$.photoUrl").value(nullValue()));
    }

    /** 다른 트랜잭션이 행을 바꾸고 아직 커밋하지 않은 동안 요청을 보낸다. */
    private void whileRowIsChanged(String assignment, Request request) {
        var response = transaction.execute(status -> {
            jdbc.update("UPDATE trainer_profiles SET " + assignment + " WHERE user_id = ?", userId(TRAINER));
            var pending = CompletableFuture.supplyAsync(() -> {
                try {
                    return request.send().andReturn().getResponse().getStatus();
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
            // 요청이 행 잠금을 기다리기 시작한 뒤에 커밋한다. 트랜잭션 밖 연결로 확인해야 최신 상태가 보인다.
            await().atMost(Duration.ofSeconds(10)).pollInSameThread().until(() -> CompletableFuture.supplyAsync(() ->
                    jdbc.queryForObject("""
                            SELECT count(*) FROM pg_stat_activity
                            WHERE datname = current_database() AND wait_event_type = 'Lock'
                            """, Integer.class)).join() > 0);
            return pending;
        });
        assertThat(response.orTimeout(10, TimeUnit.SECONDS).join()).isBetween(200, 299);
    }

    private interface Request {
        ResultActions send() throws Exception;
    }

    private void restore(String email, String bio, boolean available, String... specialties) {
        long id = userId(email);
        jdbc.update("UPDATE trainer_profiles SET bio = ?, is_available = ? WHERE user_id = ?", bio, available, id);
        jdbc.update("DELETE FROM trainer_specialties WHERE user_id = ?", id);
        for (String exercise : specialties) {
            jdbc.update("INSERT INTO trainer_specialties (user_id, exercise) VALUES (?, ?)", id, exercise);
        }
    }

    private void rejected(String field, String value, String errorField, String message) throws Exception {
        assertError(as(TRAINER, save(with(field, value))), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(errorField))
                .andExpect(jsonPath("$.fieldErrors[0].message").value(message));
    }

    private String with(String field, String value) {
        var profile = (ObjectNode) mapper.readTree(PROFILE);
        // 18000.0 같은 표기를 그대로 보내기 위해 문자열로 바꿔 넣는다.
        profile.put(field, "__value__");
        return profile.toString().replace("\"__value__\"", value);
    }

    private String quoted(String value) {
        return mapper.writeValueAsString(value);
    }

    private static MockHttpServletRequestBuilder save(String body) {
        return json(put(MINE), body);
    }

    private static AbstractMockHttpServletRequestBuilder<?> upload(byte[] bytes) {
        return multipart(HttpMethod.PUT, PHOTO).file(new MockMultipartFile("file", "photo.jpg", "image/jpeg", bytes));
    }

    private String uploadPhoto(byte[] bytes) throws Exception {
        JsonNode response = body(as(TRAINER, upload(bytes)).andExpect(status().isOk()));
        return response.get("photoUrl").asString();
    }

    private static byte[] png() throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static String path(String url) {
        return url.substring(url.indexOf(PREFIX));
    }

    private static String key(String url) {
        return url.substring(url.lastIndexOf('/') + 1);
    }
}
