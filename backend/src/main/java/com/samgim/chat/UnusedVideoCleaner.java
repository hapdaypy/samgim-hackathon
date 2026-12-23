package com.samgim.chat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import com.samgim.media.MediaStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class UnusedVideoCleaner {
    private static final Logger log = LoggerFactory.getLogger(UnusedVideoCleaner.class);
    private static final String UNUSED =
            "NOT EXISTS (SELECT 1 FROM feedback_messages m WHERE m.video_id = videos.id)";

    private final JdbcClient jdbc;
    private final MediaStorage storage;
    private final Duration retention;

    UnusedVideoCleaner(JdbcClient jdbc, MediaStorage storage,
                       @Value("${app.media.unused-retention}") Duration retention) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${app.media.cleanup-interval}")
    void clean() {
        var expired = jdbc.sql("SELECT id, storage_key FROM videos WHERE created_at < :cutoff AND " + UNUSED)
                .param("cutoff", Instant.now().minus(retention).atOffset(ZoneOffset.UTC))
                .query((row, number) -> new Expired(row.getLong("id"), row.getString("storage_key")))
                .list();
        expired.forEach(this::delete);
    }

    private void delete(Expired video) {
        try {
            int deleted = jdbc.sql("DELETE FROM videos WHERE id = :id AND " + UNUSED)
                    .param("id", video.id())
                    .update();
            if (deleted == 1) {
                storage.deleteVideo(video.storageKey());
            }
        } catch (DataIntegrityViolationException exception) {
            log.debug("그 사이 첨부된 영상은 남깁니다: {}", video.id(), exception);
        } catch (RuntimeException exception) {
            log.warn("안 쓰는 영상을 지우지 못했습니다: {}", video.id(), exception);
        }
    }

    private record Expired(long id, String storageKey) {}
}
