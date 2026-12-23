package com.samgim.chat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.StandardSocketOptions;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import com.samgim.common.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 연결을 끊는 상황은 MockMvc로 만들 수 없어 서버를 띄운다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "logging.level.com.samgim.common.ApiExceptionHandler=DEBUG")
@ExtendWith(OutputCaptureExtension.class)
class ClientDisconnectIntegrationTest extends ChatTestSupport {
    private static final String DISCONNECTED = "클라이언트가 연결을 끊었습니다.";

    @LocalServerPort int port;
    @Autowired TransactionTemplate transaction;

    @Test
    void abortedVideoDownloadsAreNotErrors(CapturedOutput output) throws Exception {
        // 서버의 송신 버퍼보다 커야 끊는 시점에 아직 쓰는 중이다.
        byte[] video = Arrays.copyOf(mp4(), 20 * 1024 * 1024);
        long videoId = body(as(MEMBER, upload("a.mp4", video, "1000"))).get("id").asLong();
        String url = body(create(MEMBER, request(TRAINER, "영상").put("videoId", videoId)))
                .get("message").get("video").get("url").asString();
        String path = url.substring(url.indexOf(PREFIX));

        for (String range : new String[] {"", "Range: bytes=100-\r\n", "Range: bytes=0-9,20-\r\n"}) {
            int start = output.length();
            try (var socket = send(path, range)) {
                assertThat(socket.getInputStream().readNBytes(1024)).hasSize(1024);
                reset(socket);
            }
            assertQuiet(output, start);
        }
    }

    @Test
    void abortedJsonResponsesAreNotErrors(CapturedOutput output) throws Exception {
        long threadId = createThread(MEMBER, TRAINER);
        // 응답 버퍼보다 커야 본문을 쓰는 도중에 실패한다.
        for (int index = 0; index < 5; index++) {
            send(MEMBER, threadId, message("가".repeat(2000)));
        }
        String token = tokens.issue(userId(MEMBER), Role.MEMBER).accessToken();
        int start = output.length();

        // 조회가 잠금을 기다리는 동안 끊으면 응답은 반드시 끊긴 연결에 쓰게 된다.
        var socket = transaction.execute(status -> {
            jdbc.execute("LOCK TABLE feedback_messages IN ACCESS EXCLUSIVE MODE");
            try {
                var opened = send(THREADS + "/" + threadId + "/messages", "Authorization: Bearer " + token + "\r\n");
                await().atMost(Duration.ofSeconds(10)).pollInSameThread().until(() -> CompletableFuture.supplyAsync(() ->
                        jdbc.queryForObject("""
                                SELECT count(*) FROM pg_stat_activity
                                WHERE datname = current_database() AND wait_event_type = 'Lock'
                                """, Integer.class)).join() > 0);
                reset(opened);
                return opened;
            } catch (IOException exception) {
                throw new IllegalStateException(exception);
            }
        });

        assertThat(socket.isClosed()).isTrue();
        assertQuiet(output, start);
    }

    private Socket send(String path, String headers) throws IOException {
        var socket = new Socket();
        socket.setOption(StandardSocketOptions.SO_RCVBUF, 4096);
        socket.setSoTimeout(10_000);
        socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\n" + headers + "\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        return socket;
    }

    private static void reset(Socket socket) throws IOException {
        socket.setSoLinger(true, 0);
        socket.close();
    }

    private static void assertQuiet(CapturedOutput output, int start) {
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            String logged = output.toString().substring(start);
            return logged.contains(DISCONNECTED) || logged.contains(" ERROR ") || logged.contains(" WARN ");
        });
        assertThat(output.toString().substring(start)).contains(DISCONNECTED).doesNotContain(" ERROR ", " WARN ");
    }
}
