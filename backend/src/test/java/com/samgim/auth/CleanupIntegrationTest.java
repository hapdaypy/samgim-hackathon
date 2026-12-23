package com.samgim.auth;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;

import com.samgim.media.MediaStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CleanupIntegrationTest extends AccountTestSupport {
    @Autowired CleanupJobs jobs;
    @Autowired ExpiredAuthCleaner cleaner;
    @Autowired MediaStorage storage;
    @Value("${app.media.dir}") Path mediaDir;

    @BeforeEach
    void emptyJobs() {
        jdbc.update("DELETE FROM cleanup_jobs");
    }

    @Test
    void unlinksKakaoAndRetriesFailures() {
        String done = kakaoId();
        String already = kakaoId();
        String failing = kakaoId();
        KAKAO.unlinkResponses.put(already,
                new FakeKakao.Response(400, "{\"msg\":\"NotRegisteredUserException\",\"code\":-101}"));
        KAKAO.unlinkResponses.put(failing, new FakeKakao.Response(500, "{}"));
        add(jobs -> {
            jobs.addKakaoUnlink(done);
            jobs.addKakaoUnlink(already);
            jobs.addKakaoUnlink(failing);
        });
        jobs.runDue();
        assertThat(KAKAO.unlinked).contains(done, already, failing);
        assertThat(KAKAO.unlinkAuthorizations).contains("KakaoAK test-admin-key");
        assertThat(count("SELECT count(*) FROM cleanup_jobs")).isOne();
        assertThat(count("""
                SELECT count(*) FROM cleanup_jobs
                WHERE target = ? AND attempts = 1 AND running_until IS NULL AND next_attempt_at > now()
                """, failing)).isOne();

        jobs.runDue();
        assertThat(KAKAO.unlinked).filteredOn(failing::equals).hasSize(1);
        KAKAO.unlinkResponses.remove(failing);
        jdbc.update("UPDATE cleanup_jobs SET next_attempt_at = now()");
        jobs.runDue();
        assertThat(count("SELECT count(*) FROM cleanup_jobs")).isZero();
    }

    @Test
    void keepsTheLinkWhenTheAccountExistsAgain() {
        String kakaoId = kakaoId();
        jdbc.update("UPDATE users SET kakao_id = ? WHERE email = ?", kakaoId, createMember());
        add(jobs -> jobs.addKakaoUnlink(kakaoId));
        jobs.runDue();
        assertThat(KAKAO.unlinked).doesNotContain(kakaoId);
        assertThat(count("SELECT count(*) FROM cleanup_jobs")).isZero();
    }

    @Test
    void doesNotRunTwiceWhileRunning() {
        String kakaoId = kakaoId();
        add(jobs -> jobs.addKakaoUnlink(kakaoId));
        jdbc.update("UPDATE cleanup_jobs SET attempts = 1, running_until = now() + interval '1 minute'");
        jobs.runDue();
        assertThat(KAKAO.unlinked).doesNotContain(kakaoId);
        jdbc.update("UPDATE cleanup_jobs SET running_until = now() - interval '1 second'");
        jobs.runDue();
        assertThat(KAKAO.unlinked).containsOnlyOnce(kakaoId);
        assertThat(count("SELECT count(*) FROM cleanup_jobs")).isZero();
    }

    @Test
    void deletesMediaFilesAndKeepsFailedJobs() throws IOException {
        String video = UUID.randomUUID().toString().replace("-", "") + ".mp4";
        String photo = UUID.randomUUID().toString().replace("-", "") + ".jpg";
        String missing = UUID.randomUUID().toString().replace("-", "") + ".webp";
        String stuck = UUID.randomUUID().toString().replace("-", "") + ".mov";
        storage.saveVideo(video, new ByteArrayInputStream(new byte[] {1}));
        storage.savePhoto(photo, new byte[] {1});
        // 비어 있지 않은 폴더는 지울 수 없어 실패를 만든다.
        Path blocker = Files.createDirectories(mediaDir.resolve("videos").resolve(stuck));
        Path inside = Files.createFile(blocker.resolve("x"));
        add(jobs -> {
            jobs.addMediaDelete(video);
            jobs.addMediaDelete(photo);
            jobs.addMediaDelete(missing);
            jobs.addMediaDelete(stuck);
        });
        jobs.runDue();
        assertThat(mediaDir.resolve("videos").resolve(video)).doesNotExist();
        assertThat(mediaDir.resolve("photos").resolve(photo)).doesNotExist();
        assertThat(jdbc.queryForList("SELECT target FROM cleanup_jobs", String.class)).containsExactly(stuck);
        assertThat(count("SELECT attempts FROM cleanup_jobs")).isOne();
        Files.delete(inside);
        Files.delete(blocker);
    }

    @Test
    void leavesFormDeletionToStaffAndRequiresATransaction() {
        add(jobs -> jobs.addFormDelete("ABCDE12345"));
        jobs.runDue();
        assertThat(count("SELECT count(*) FROM cleanup_jobs WHERE kind = 'FORM_DELETE' AND attempts = 0")).isOne();
        assertThatThrownBy(() -> jobs.addFormDelete("ABCDE12345"))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void purgesExpiredSessionsTokensVerificationsAndTickets() {
        String expired = createMember();
        String valid = createMember();
        openSession(expired);
        openSession(valid);
        openSession(valid);
        jdbc.update("UPDATE auth_sessions SET expires_at = now() - interval '1 second' WHERE user_id = ?",
                userId(expired));
        // 살아 있는 세션의 만료된 갱신 토큰도 지운다.
        jdbc.update("""
                UPDATE refresh_tokens SET expires_at = now() - interval '1 second'
                WHERE token_hash = (SELECT t.token_hash FROM refresh_tokens t JOIN auth_sessions s
                                    ON s.id = t.session_id WHERE s.user_id = ? LIMIT 1)
                """, userId(valid));
        verification("'expired'", "now() - interval '1 hour'", expired, "now() - interval '2 hours'");
        verification("NULL", "NULL", expired, "now() - interval '2 hours'");
        verification("'valid-" + valid + "'", "now() + interval '10 minutes'", valid, "now() - interval '2 hours'");
        ticket("expired-" + expired, "now() - interval '1 second'");
        ticket("valid-" + valid, "now() + interval '10 minutes'");

        cleaner.clean();

        assertThat(sessionCount(expired)).isZero();
        assertThat(sessionCount(valid)).isEqualTo(2);
        assertThat(count("""
                SELECT count(*) FROM refresh_tokens t JOIN auth_sessions s ON s.id = t.session_id WHERE s.user_id = ?
                """, userId(valid))).isOne();
        assertThat(count("SELECT count(*) FROM email_verifications WHERE email = ?", expired)).isZero();
        assertThat(count("SELECT count(*) FROM email_verifications WHERE email = ?", valid)).isOne();
        assertThat(count("SELECT count(*) FROM kakao_tickets WHERE token_hash = ?", "expired-" + expired)).isZero();
        assertThat(count("SELECT count(*) FROM kakao_tickets WHERE token_hash = ?", "valid-" + valid)).isOne();
    }

    private void verification(String tokenHash, String tokenExpiresAt, String email, String createdAt) {
        String hash = tokenHash.equals("'expired'") ? "'expired-" + email + "'" : tokenHash;
        jdbc.update("""
                INSERT INTO email_verifications (email, purpose, code_hash, expires_at, token_hash, token_expires_at,
                                                 created_at)
                VALUES (?, 'SIGNUP', 'x', now() - interval '1 hour', %s, %s, %s)
                """.formatted(hash, tokenExpiresAt, createdAt), email);
    }

    private void ticket(String hash, String expiresAt) {
        jdbc.update("INSERT INTO kakao_tickets (token_hash, kakao_id, expires_at) VALUES (?, '1', " + expiresAt + ")",
                hash.substring(0, Math.min(64, hash.length())));
    }

    private void add(Consumer<CleanupJobs> work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.accept(jobs));
    }

    private static String kakaoId() {
        return Long.toString(FakeKakao.User.of(null, null, null).id);
    }
}
