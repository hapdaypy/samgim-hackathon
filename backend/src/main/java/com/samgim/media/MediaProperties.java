package com.samgim.media;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.media")
record MediaProperties(Path dir, String urlSecret) {
    MediaProperties {
        if (dir == null || dir.toString().isBlank()) {
            throw new IllegalArgumentException("MEDIA_DIR에 저장 폴더를 지정해야 합니다.");
        }
        if (urlSecret == null || urlSecret.isBlank() || urlSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("MEDIA_URL_SECRET은 UTF-8 기준 32바이트 이상이어야 합니다.");
        }
    }

    @Override
    public String toString() {
        return "MediaProperties[dir=" + dir + "]";
    }
}
