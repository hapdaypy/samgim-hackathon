package com.samgim.media;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(MediaProperties.class)
public final class MediaStorage {
    private static final Logger log = LoggerFactory.getLogger(MediaStorage.class);
    private static final Pattern PHOTO_KEY = Pattern.compile("[0-9a-f]{32}\\.(jpg|png|webp)");

    private static final Pattern VIDEO_KEY = Pattern.compile("[0-9a-f]{32}\\.(mp4|mov|webm)");

    private final Path photos;
    private final Path videos;

    MediaStorage(MediaProperties properties) {
        this.photos = properties.dir().resolve("photos");
        this.videos = properties.dir().resolve("videos");
        try {
            Files.createDirectories(photos);
            Files.createDirectories(videos);
        } catch (IOException exception) {
            throw new UncheckedIOException("MEDIA_DIR를 만들 수 없습니다.", exception);
        }
    }

    public void savePhoto(String key, byte[] bytes) {
        try {
            Path temporary = Files.createTempFile(photos, ".upload-", ".tmp");
            try {
                Files.write(temporary, bytes);
                Files.move(temporary, photos.resolve(key), StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("사진을 저장하지 못했습니다.", exception);
        }
    }

    public void deletePhoto(String key) {
        try {
            Files.deleteIfExists(photos.resolve(key));
        } catch (IOException exception) {
            log.warn("사진 파일을 지우지 못했습니다: {}", key, exception);
        }
    }

    public Optional<Path> findPhoto(String key) {
        if (!PHOTO_KEY.matcher(key).matches()) {
            return Optional.empty();
        }
        return Optional.of(photos.resolve(key)).filter(Files::isRegularFile);
    }

    public void saveVideo(String key, InputStream content) {
        try {
            Path temporary = Files.createTempFile(videos, ".upload-", ".tmp");
            try {
                Files.copy(content, temporary, StandardCopyOption.REPLACE_EXISTING);
                Files.move(temporary, videos.resolve(key), StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("영상을 저장하지 못했습니다.", exception);
        }
    }

    public void deleteVideo(String key) {
        try {
            Files.deleteIfExists(videos.resolve(key));
        } catch (IOException exception) {
            log.warn("영상 파일을 지우지 못했습니다: {}", key, exception);
        }
    }

    /** 사진이나 영상 파일을 지운다. 없으면 그냥 지나가고, 지우지 못하면 예외를 던져 다시 시도할 수 있게 한다. */
    public void delete(String key) {
        Path folder = PHOTO_KEY.matcher(key).matches() ? photos : VIDEO_KEY.matcher(key).matches() ? videos : null;
        if (folder == null) {
            throw new IllegalArgumentException("알 수 없는 파일 키입니다.");
        }
        try {
            Files.deleteIfExists(folder.resolve(key));
        } catch (IOException exception) {
            throw new UncheckedIOException("파일을 지우지 못했습니다.", exception);
        }
    }

    public Optional<Path> findVideo(String key) {
        if (!VIDEO_KEY.matcher(key).matches()) {
            return Optional.empty();
        }
        return Optional.of(videos.resolve(key)).filter(Files::isRegularFile);
    }
}
