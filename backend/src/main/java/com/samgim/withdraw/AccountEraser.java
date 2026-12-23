package com.samgim.withdraw;

import java.util.List;

import com.samgim.admin.ActiveWork;
import com.samgim.admin.WithdrawalRecords;
import com.samgim.auth.AuthSessions;
import com.samgim.auth.CleanupJobs;
import com.samgim.call.CallTermination;
import com.samgim.chat.ThreadTermination;
import com.samgim.trainer.TrainerStatusTrigger;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 명세 08·09·11의 표대로 지운다. 외래 키에 CASCADE가 없어 참조하는 쪽부터 지운다.
 * {@code users}를 참조하는 테이블을 새로 만들면 여기에 더해야 한다.
 */
@Component
class AccountEraser {
    /** 함께 지우는 대화. */
    private static final String THREADS =
            "SELECT id FROM feedback_threads WHERE member_id = :id OR trainer_id = :id";

    private final JdbcClient jdbc;
    private final ActiveWork activeWork;
    private final ThreadTermination threads;
    private final CallTermination calls;
    private final WithdrawalRecords records;
    private final AuthSessions sessions;
    private final CleanupJobs cleanup;
    private final ApplicationEventPublisher events;

    AccountEraser(JdbcClient jdbc, ActiveWork activeWork, ThreadTermination threads, CallTermination calls,
                  WithdrawalRecords records, AuthSessions sessions, CleanupJobs cleanup,
                  ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.activeWork = activeWork;
        this.threads = threads;
        this.calls = calls;
        this.records = records;
        this.sessions = sessions;
        this.cleanup = cleanup;
        this.events = events;
    }

    /** {@link ActiveWork#lock}을 부르고 사용자 행을 FOR UPDATE로 잠근 트랜잭션에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void erase(long userId) {
        var activeCalls = calls.activeCalls(userId);
        // 묶인 크레딧은 여기서 환불되고, 받은 자동 배정은 다음 트레이너에게 넘어간다.
        activeWork.end(userId);
        // 신고에 남기는 통화 시각에 종료 시각이 들어가게 통화를 끝낸 뒤, 지우기 전에 복사한다.
        records.apply(userId);

        // 지우는 동안 리뷰처럼 대상 행만 잠그는 쓰기가 끼어들지 않게 잠근다.
        var threadIds = ids(THREADS + " ORDER BY id FOR UPDATE", userId);
        var requestIds = ids("""
                SELECT r.id FROM call_requests r
                WHERE r.member_id = :id OR r.trainer_id = :id
                   OR EXISTS (SELECT 1 FROM calls c WHERE c.call_request_id = r.id AND c.trainer_id = :id)
                ORDER BY r.id FOR UPDATE
                """, userId);
        var callIds = ids("SELECT id FROM calls WHERE member_id = :id OR trainer_id = :id ORDER BY id FOR UPDATE",
                userId);

        threads.announceRemoval(userId);
        calls.announceRemoval(userId, activeCalls);
        events.publishEvent(new TrainerStatusTrigger(userId));

        eraseCredits(userId, threadIds, requestIds);
        delete("DELETE FROM reviews WHERE thread_id IN (:ids)", threadIds);
        delete("DELETE FROM reviews WHERE call_id IN (:ids)", callIds);
        delete("DELETE FROM calls WHERE id IN (:ids)", callIds);
        delete("DELETE FROM call_assignments WHERE call_request_id IN (:ids)", requestIds);
        // 다른 트레이너의 요청에 남은 이 트레이너의 배정.
        update("DELETE FROM call_assignments WHERE trainer_id = :id", userId);
        delete("DELETE FROM call_requests WHERE id IN (:ids)", requestIds);

        // 회원의 영상과, 지우는 대화에 올라온 영상.
        var videos = jdbc.sql("""
                SELECT id, storage_key FROM videos
                WHERE owner_id = :id
                   OR id IN (SELECT video_id FROM feedback_messages WHERE thread_id IN (%s))
                """.formatted(THREADS))
                .param("id", userId)
                .query((row, number) -> new Video(row.getLong("id"), row.getString("storage_key")))
                .list();
        delete("DELETE FROM feedback_messages WHERE thread_id IN (:ids)", threadIds);
        delete("DELETE FROM feedback_threads WHERE id IN (:ids)", threadIds);
        delete("DELETE FROM videos WHERE id IN (:ids)", videos.stream().map(Video::id).toList());
        videos.forEach(video -> cleanup.addMediaDelete(video.storageKey()));

        update("DELETE FROM analysis_measurements WHERE analysis_id IN "
                + "(SELECT id FROM analyses WHERE user_id = :id)", userId);
        update("DELETE FROM analyses WHERE user_id = :id", userId);
        eraseProfile(userId);
        eraseAccount(userId);
    }

    /** 트레이너에게 쌓인 금액과 회원의 이력은 연결만 끊고, 양쪽이 다 없는 기록은 지운다. */
    private void eraseCredits(long userId, List<Long> threadIds, List<Long> requestIds) {
        // 회원의 것은 트레이너에게 쌓인 기록만 남긴다.
        update("""
                DELETE FROM credit_entries
                WHERE member_id = :id AND (status <> 'DONE' OR trainer_id IS NULL)
                """, userId);
        delete("UPDATE credit_entries SET thread_id = NULL WHERE thread_id IN (:ids)", threadIds);
        delete("UPDATE credit_entries SET call_request_id = NULL WHERE call_request_id IN (:ids)", requestIds);
        update("UPDATE credit_entries SET member_id = NULL WHERE member_id = :id", userId);
        update("DELETE FROM credit_entries WHERE trainer_id = :id AND member_id IS NULL", userId);
        update("UPDATE credit_entries SET trainer_id = NULL WHERE trainer_id = :id", userId);
    }

    private void eraseProfile(long userId) {
        jdbc.sql("SELECT photo_key, application_code FROM trainer_profiles WHERE user_id = :id")
                .param("id", userId)
                .query((row, number) -> new Profile(row.getString("photo_key"), row.getString("application_code")))
                .optional()
                .ifPresent(profile -> {
                    if (profile.photoKey() != null) {
                        cleanup.addMediaDelete(profile.photoKey());
                    }
                    cleanup.addFormDelete(profile.applicationCode());
                });
        update("DELETE FROM trainer_specialties WHERE user_id = :id", userId);
        update("DELETE FROM trainer_profiles WHERE user_id = :id", userId);
    }

    private void eraseAccount(long userId) {
        var user = jdbc.sql("SELECT email, kakao_id FROM users WHERE id = :id")
                .param("id", userId)
                .query((row, number) -> new Login(row.getString("email"), row.getString("kakao_id")))
                .single();
        update("DELETE FROM user_agreements WHERE user_id = :id", userId);
        // 커밋한 뒤 WebSocket이 4401로 끊긴다.
        sessions.deleteAll(userId);
        update("DELETE FROM credit_wallets WHERE member_id = :id", userId);
        jdbc.sql("DELETE FROM email_verifications WHERE email = :email").param("email", user.email()).update();
        jdbc.sql("DELETE FROM kakao_tickets WHERE email = :email OR kakao_id = :kakaoId")
                .param("email", user.email())
                .param("kakaoId", user.kakaoId())
                .update();
        // 카카오 advisory lock은 잡지 않는다. 연결이 advisory lock, 사용자 행 순서라 교착이 난다.
        if (user.kakaoId() != null) {
            cleanup.addKakaoUnlink(user.kakaoId());
        }
        update("DELETE FROM users WHERE id = :id", userId);
    }

    private List<Long> ids(String sql, long userId) {
        return jdbc.sql(sql).param("id", userId).query(Long.class).list();
    }

    private void update(String sql, long userId) {
        jdbc.sql(sql).param("id", userId).update();
    }

    private void delete(String sql, List<Long> ids) {
        if (!ids.isEmpty()) {
            jdbc.sql(sql).param("ids", ids).update();
        }
    }

    private record Video(long id, String storageKey) {}

    private record Profile(String photoKey, String applicationCode) {}

    private record Login(String email, String kakaoId) {}
}
