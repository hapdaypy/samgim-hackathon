package com.samgim.auth;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicBoolean;

import com.samgim.media.MediaStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 커밋한 뒤에 해야 하는 뒤처리({@code cleanup_jobs}). 지우는 트랜잭션에서 작업을 넣으면 곧 실행하고,
 * 실패하면 나중에 다시 한다. FORM_DELETE는 담당자가 처리하므로 실행하지 않는다.
 */
@Component
public class CleanupJobs {
    private static final Logger log = LoggerFactory.getLogger(CleanupJobs.class);
    private static final Duration RUNNING = Duration.ofMinutes(1);
    private static final Duration MAX_BACKOFF = Duration.ofHours(1);

    private final JdbcClient jdbc;
    private final KakaoClient kakao;
    private final MediaStorage storage;
    private final TransactionTemplate transaction;
    private final AtomicBoolean running = new AtomicBoolean();

    CleanupJobs(JdbcClient jdbc, KakaoClient kakao, MediaStorage storage,
                PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.kakao = kakao;
        this.storage = storage;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** 계정을 지우는 트랜잭션에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void addKakaoUnlink(String kakaoId) {
        add("KAKAO_UNLINK", kakaoId);
    }

    /** fileKey는 videos.storage_key나 trainer_profiles.photo_key다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void addMediaDelete(String fileKey) {
        add("MEDIA_DELETE", fileKey);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void addFormDelete(String applicationCode) {
        add("FORM_DELETE", applicationCode);
    }

    /** 가입·연결과 연결 끊기가 겹치지 않게 카카오 회원번호별로 트랜잭션이 끝날 때까지 잠근다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockKakao(String kakaoId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "kakao:" + kakaoId)
                .query((row, number) -> 0)
                .single();
    }

    /**
     * {@link #lockKakao} 뒤에 부른다. 아직 시도하지 않은 연결 끊기는 지우고 true다. 한 번이라도 시도한 작업이
     * 있으면 곧 다시 하도록 당기고 false다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean cancelUnlink(String kakaoId) {
        int hurried = jdbc.sql("""
                UPDATE cleanup_jobs SET next_attempt_at = :now
                WHERE kind = 'KAKAO_UNLINK' AND target = :target AND attempts > 0
                """)
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .param("target", kakaoId)
                .update();
        if (hurried > 0) {
            return false;
        }
        jdbc.sql("DELETE FROM cleanup_jobs WHERE kind = 'KAKAO_UNLINK' AND target = :target")
                .param("target", kakaoId)
                .update();
        return true;
    }

    // 카카오를 기다리는 동안 다른 예약 작업(통화 시간 제한 등)이 밀리지 않게 따로 실행한다.
    @Scheduled(initialDelayString = "${app.cleanup.job-interval}", fixedDelayString = "${app.cleanup.job-interval}")
    void schedule() {
        if (running.compareAndSet(false, true)) {
            Thread.ofVirtual().start(() -> {
                try {
                    runDue();
                } catch (RuntimeException exception) {
                    log.warn("뒤처리 작업을 실행하지 못했습니다.", exception);
                } finally {
                    running.set(false);
                }
            });
        }
    }

    void runDue() {
        jdbc.sql("""
                SELECT id, kind, target FROM cleanup_jobs
                WHERE kind IN ('KAKAO_UNLINK', 'MEDIA_DELETE') AND next_attempt_at <= :now
                  AND (running_until IS NULL OR running_until <= :now)
                ORDER BY next_attempt_at, id LIMIT 100
                """)
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .query((row, number) -> new Job(row.getLong("id"), row.getString("kind"), row.getString("target")))
                .list()
                .forEach(this::run);
    }

    private void run(Job job) {
        Integer attempts = transaction.execute(status -> claim(job));
        if (attempts == null) {
            return;
        }
        try {
            if (job.kind().equals("KAKAO_UNLINK")) {
                kakao.unlink(job.target());
            } else {
                storage.delete(job.target());
            }
        } catch (RuntimeException exception) {
            log.warn("뒤처리 작업 {}({})에 실패해 다시 시도합니다: {}", job.id(), job.kind(),
                    exception.getClass().getSimpleName());
            Duration backoff = Duration.ofMinutes(1L << Math.min(attempts - 1, 10));
            if (backoff.compareTo(MAX_BACKOFF) > 0) {
                backoff = MAX_BACKOFF;
            }
            jdbc.sql("UPDATE cleanup_jobs SET running_until = NULL, next_attempt_at = :next WHERE id = :id")
                    .param("next", Instant.now().plus(backoff).atOffset(ZoneOffset.UTC))
                    .param("id", job.id())
                    .update();
            return;
        }
        delete(job.id());
    }

    /** 이번에 실행해야 하면 시도 횟수, 아니면 null. */
    private Integer claim(Job job) {
        if (job.kind().equals("KAKAO_UNLINK")) {
            lockKakao(job.target());
            boolean accountExists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE kakao_id = :kakaoId)")
                    .param("kakaoId", job.target())
                    .query(Boolean.class)
                    .single();
            if (accountExists) {
                delete(job.id());
                return null;
            }
        }
        Instant now = Instant.now();
        return jdbc.sql("""
                UPDATE cleanup_jobs SET attempts = attempts + 1, running_until = :until
                WHERE id = :id AND next_attempt_at <= :now AND (running_until IS NULL OR running_until <= :now)
                RETURNING attempts
                """)
                .param("until", now.plus(RUNNING).atOffset(ZoneOffset.UTC))
                .param("id", job.id())
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(Integer.class)
                .optional()
                .orElse(null);
    }

    private void add(String kind, String target) {
        var now = Instant.now().atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO cleanup_jobs (kind, target, next_attempt_at, created_at)
                VALUES (:kind, :target, :now, :now)
                """)
                .param("kind", kind)
                .param("target", target)
                .param("now", now)
                .update();
    }

    private void delete(long id) {
        jdbc.sql("DELETE FROM cleanup_jobs WHERE id = :id").param("id", id).update();
    }

    private record Job(long id, String kind, String target) {}
}
