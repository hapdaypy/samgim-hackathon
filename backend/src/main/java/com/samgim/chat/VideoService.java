package com.samgim.chat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.common.Texts;
import com.samgim.media.MediaStorage;
import com.samgim.media.MediaUrls;
import com.samgim.user.UserLocks;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
class VideoService {
    private static final int MAX_DURATION_MS = 30_000;
    private static final int MAX_FILE_NAME_LENGTH = 255;

    private final VideoRepository videos;
    private final MediaStorage storage;
    private final MediaUrls urls;

    private final UserLocks users;
    private final TransactionTemplate transaction;

    VideoService(VideoRepository videos, MediaStorage storage, MediaUrls urls, UserLocks users,
                 PlatformTransactionManager transactionManager) {
        this.users = users;
        this.transaction = new TransactionTemplate(transactionManager);
        this.videos = videos;
        this.storage = storage;
        this.urls = urls;
    }

    // 파일을 다루는 동안 DB 연결을 잡지 않도록 트랜잭션은 행을 저장할 때만 연다.
    Video upload(long memberId, MultipartFile file, Integer durationMs) {
        if (durationMs == null || durationMs < 1 || durationMs > MAX_DURATION_MS) {
            throw InvalidInput.field("durationMs", "영상 길이는 30초 이하여야 합니다.");
        }
        String contentType = VideoFormat.detect(head(file))
                .orElseThrow(() -> InvalidInput.field("file", "mp4, mov, webm 영상을 올려 주세요."));
        String extension = switch (contentType) {
            case "video/quicktime" -> ".mov";
            case "video/webm" -> ".webm";
            default -> ".mp4";
        };
        String key = UUID.randomUUID().toString().replace("-", "") + extension;
        try (InputStream content = file.getInputStream()) {
            storage.saveVideo(key, content);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }

        try {
            return transaction.execute(status -> {
                users.requireExisting(memberId);
                return videos.save(new Video(memberId, key, fileName(file.getOriginalFilename(), extension),
                        contentType, durationMs, file.getSize(), Instant.now().truncatedTo(ChronoUnit.MICROS)));
            });
        } catch (RuntimeException | Error exception) {
            storage.deleteVideo(key);
            throw exception;
        }
    }

    Content content(String videoId, String expires, String signature) {
        if (!urls.isValidVideoSignature(videoId, expires, signature)) {
            throw NotFound.create();
        }
        var video = videos.findById(Long.parseLong(videoId)).orElseThrow(NotFound::create);
        var path = storage.findVideo(video.storageKey()).orElseThrow(NotFound::create);
        return new Content(path, video.contentType());
    }

    private static byte[] head(MultipartFile file) {
        try (InputStream content = file.getInputStream()) {
            return content.readNBytes(VideoFormat.HEAD_LENGTH);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static String fileName(String original, String extension) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        var cleaned = new StringBuilder();
        name.codePoints().filter(point -> !Character.isISOControl(point)).limit(MAX_FILE_NAME_LENGTH)
                .forEach(cleaned::appendCodePoint);
        return Texts.length(cleaned.toString()) == 0 ? "video" + extension : cleaned.toString();
    }

    record Content(Path path, String contentType) {}
}
