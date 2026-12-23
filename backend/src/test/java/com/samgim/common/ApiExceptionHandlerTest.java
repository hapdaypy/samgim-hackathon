package com.samgim.common;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.converter.HttpMessageNotWritableException;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ApiExceptionHandlerTest {
    @Test
    void serverSideIoFailuresAreStillErrors(CapturedOutput output) {
        var handler = new ApiExceptionHandler();
        // 메시지가 연결 끊김과 같아도 응답 쓰기에서 난 것이 아니면 서버 오류다.
        var failures = new Exception[] {
            new IOException("Broken pipe"),
            new UncheckedIOException(new IOException("Connection reset by peer")),
            new HttpMessageNotWritableException("Could not write JSON", new IOException("Connection reset by peer"))
        };

        for (var failure : failures) {
            int start = output.length();
            assertThat(handler.handleUnexpected(failure).getStatusCode().value()).isEqualTo(500);
            assertThat(output.toString().substring(start)).contains(" ERROR ", "Unhandled API exception");
        }
    }
}
