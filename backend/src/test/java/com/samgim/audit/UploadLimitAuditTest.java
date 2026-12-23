package com.samgim.audit;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** MockMvc는 업로드 용량 제한을 적용하지 않으므로 실제 포트로 보낸다. */
class UploadLimitAuditTest extends AuditSupport {
    private static final long MEGABYTE = 1024 * 1024;

    // 파일 하나의 제한(200MB)과 요청 전체의 제한(201MB)을 각각 넘긴다.
    @ParameterizedTest
    @ValueSource(longs = {200 * MEGABYTE + 1, 202 * MEGABYTE})
    void videoOver200MegabytesIs413(long size) throws Exception {
        String boundary = "audit-boundary";
        byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"durationMs\"\r\n\r\n1000\r\n"
                + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.mp4\"\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
        var publisher = HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(
                () -> new SequenceInputStream(Collections.enumeration(List.of(
                        new ByteArrayInputStream(head), zeros(size), new ByteArrayInputStream(tail))))),
                head.length + size + tail.length);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PREFIX + "/videos"))
                .header("Authorization", "Bearer " + accessToken(MEMBER))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .timeout(Duration.ofSeconds(60))
                .POST(publisher)
                .build();

        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(413);
            assertThat(mapper.readTree(response.body()).get("code").asString()).isEqualTo("FILE_TOO_LARGE");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos", Integer.class)).isZero();
    }

    private static InputStream zeros(long size) {
        return new InputStream() {
            private long remaining = size;

            @Override
            public int read() throws IOException {
                if (remaining == 0) {
                    return -1;
                }
                remaining--;
                return 0;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                if (remaining == 0) {
                    return -1;
                }
                int count = (int) Math.min(length, remaining);
                Arrays.fill(buffer, offset, offset + count, (byte) 0);
                remaining -= count;
                return count;
            }
        };
    }
}
