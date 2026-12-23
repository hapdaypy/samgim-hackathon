package com.samgim.chat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.samgim.media.MediaStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class VideoIntegrationTest extends ChatTestSupport {
    @Autowired MediaStorage storage;
    @Autowired UnusedVideoCleaner cleaner;
    @Value("${app.media.url-secret}") String secret;

    @Test
    void uploadsAndServesASignedVideo() throws Exception {
        var uploaded = body(as(MEMBER, upload("C:\\videos/my\u0001squat.MOV", mp4(), "30000"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("mysquat.MOV"))
                .andExpect(jsonPath("$.durationMs").value(30000))
                .andExpect(jsonPath("$.sizeBytes").value(mp4().length)));
        assertThat(uploaded.size()).isEqualTo(4);
        long videoId = uploaded.get("id").asLong();
        var request = request(TRAINER, "봐주세요.").put("videoId", videoId);
        var video = body(create(MEMBER, request).andExpect(status().isCreated())).get("message").get("video");
        assertThat(video.get("id").asLong()).isEqualTo(videoId);
        var expiresAt = Instant.parse(video.get("urlExpiresAt").asString());
        assertThat(expiresAt).isBetween(Instant.now().plus(59, ChronoUnit.MINUTES),
                Instant.now().plus(61, ChronoUnit.MINUTES));
        String url = video.get("url").asString();
        assertThat(url).startsWith("http://localhost:8080/api/v1/media/videos/" + videoId + "?expires="
                + expiresAt.getEpochSecond() + "&sig=");
        String path = url.substring(url.indexOf(PREFIX));

        // 내용으로 판별하므로 파일 이름이 .MOV여도 mp4다.
        perform(get(path))
                .andExpect(status().isOk())
                .andExpect(content().contentType("video/mp4"))
                .andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
                .andExpect(content().bytes(mp4()));
        perform(head(path)).andExpect(status().isOk());
        perform(get(path).header(HttpHeaders.RANGE, "bytes=0-3"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes 0-3/" + mp4().length))
                .andExpect(content().contentType("video/mp4"))
                .andExpect(content().bytes(Arrays.copyOf(mp4(), 4)));
        perform(get(path).header(HttpHeaders.RANGE, "bytes=100000-"))
                .andExpect(status().isRequestedRangeNotSatisfiable());
    }

    @Test
    void rejectsInvalidUploads() throws Exception {
        assertError(as(MEMBER, multipart(PREFIX + "/videos").param("durationMs", "1000")), 400, "INVALID_INPUT")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("file"));
        for (String duration : Arrays.asList(null, "0", "30001", "-1", "")) {
            assertError(as(MEMBER, upload("a.mp4", mp4(), duration)), 400, "INVALID_INPUT")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("durationMs"))
                    .andExpect(jsonPath("$.fieldErrors[0].message").value("영상 길이는 30초 이하여야 합니다."));
        }
        for (String duration : List.of("abc", "1.5", "99999999999")) {
            assertError(as(MEMBER, upload("a.mp4", mp4(), duration)), 400, "INVALID_INPUT");
        }
        for (byte[] bytes : List.of("영상이 아닌 글".getBytes(StandardCharsets.UTF_8), new byte[0])) {
            assertError(as(MEMBER, upload("a.mp4", bytes, "1000")), 400, "INVALID_INPUT")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("file"))
                    .andExpect(jsonPath("$.fieldErrors[0].message").value("mp4, mov, webm 영상을 올려 주세요."));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos", Integer.class)).isZero();

        as(MEMBER, upload("", "\0\0\0\u0008moov".getBytes(StandardCharsets.ISO_8859_1), "1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("video.mov"));
        assertThat(jdbc.queryForObject("SELECT storage_key FROM videos", String.class))
                .matches("[0-9a-f]{32}\\.mov");
        as(MEMBER, upload("가".repeat(300), mp4(), "1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName", matchesPattern("가{255}")));
    }

    @Test
    void trainersCannotUpload() throws Exception {
        assertError(as(TRAINER, upload("a.mp4", mp4(), "1000")), 403, "FORBIDDEN");
        assertError(perform(upload("a.mp4", mp4(), "1000")), 401, "UNAUTHORIZED");
    }

    @Test
    void tamperedExpiredOrMalformedUrlsReturn404() throws Exception {
        long id = uploadVideo(MEMBER);
        long later = Instant.now().getEpochSecond() + 60;
        String url = PREFIX + "/media/videos/" + id;
        String valid = sign(id + ":" + later);
        perform(get(url).param("expires", "" + later).param("sig", valid)).andExpect(status().isOk());

        long past = Instant.now().getEpochSecond() - 1;
        notFound(url, "" + past, sign(id + ":" + past));
        notFound(url, "" + (later + 1), valid);
        notFound(url, "" + later, valid.toUpperCase());
        notFound(url, "" + later, valid.substring(1));
        notFound(url, "" + later, "");
        notFound(url, "" + later, null);
        notFound(url, null, valid);
        for (String expires : List.of("abc", "0", "-1", "0" + later, "9999999999999999999", "99999999999999999999")) {
            notFound(url, expires, sign(id + ":" + expires));
        }
        for (String videoId : List.of("abc", "0", "0" + id, "9999999999999999999", "" + (id + 1000))) {
            notFound(PREFIX + "/media/videos/" + videoId, "" + later, sign(videoId + ":" + later));
        }
        notFound(PREFIX + "/media/videos/" + (id + 1), "" + later, valid);

        storage.deleteVideo(jdbc.queryForObject("SELECT storage_key FROM videos WHERE id = ?", String.class, id));
        notFound(url, "" + later, valid);
    }

    @Test
    void cleanerDeletesOnlyOldUnusedVideos() throws Exception {
        long old = uploadVideo(MEMBER);
        long recent = uploadVideo(MEMBER);
        long attached = uploadVideo(MEMBER);
        create(MEMBER, request(TRAINER, "봐주세요.").put("videoId", attached)).andExpect(status().isCreated());
        var dayAgo = Instant.now().minus(25, ChronoUnit.HOURS).atOffset(ZoneOffset.UTC);
        jdbc.update("UPDATE videos SET created_at = ? WHERE id IN (?, ?)", dayAgo, old, attached);
        String oldKey = key(old);
        String recentKey = key(recent);
        String attachedKey = key(attached);

        cleaner.clean();

        assertThat(jdbc.queryForList("SELECT id FROM videos ORDER BY id", Long.class))
                .containsExactly(recent, attached);
        assertThat(storage.findVideo(oldKey)).isEmpty();
        assertThat(storage.findVideo(recentKey)).isPresent();
        assertThat(storage.findVideo(attachedKey)).isPresent();
    }

    private String key(long videoId) {
        return jdbc.queryForObject("SELECT storage_key FROM videos WHERE id = ?", String.class, videoId);
    }

    private void notFound(String url, String expires, String signature) throws Exception {
        var request = get(url);
        if (expires != null) {
            request.param("expires", expires);
        }
        if (signature != null) {
            request.param("sig", signature);
        }
        assertError(perform(request), 404, "NOT_FOUND");
    }

    private String sign(String value) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }
}
