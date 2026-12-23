package com.samgim.admin;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import com.samgim.auth.SignupBans;
import com.samgim.common.Role;
import com.samgim.user.User;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** 탈퇴할 때의 신고, 감사 로그, 재가입 차단. */
@Component
public class WithdrawalRecords {
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final SignupBans bans;

    WithdrawalRecords(JdbcClient jdbc, ObjectMapper mapper, SignupBans bans) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.bans = bans;
    }

    /**
     * 사용자 행을 잠근 트랜잭션에서, 대화·통화·사용자를 지우기 전에 부른다. 처리 중인 신고에는 복사본을 남기고,
     * 나머지 신고와 관련 감사 로그를 지운다. 정지 중이면 재가입 차단을 만든다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(long userId) {
        Instant now = Rows.now();
        var user = jdbc.sql("SELECT u.name, u.role, u.email, u.kakao_id, u.suspended_until, "
                        + User.suspendedSql("u") + " AS suspended FROM users u WHERE u.id = :id")
                .param("id", userId)
                .param("now", Rows.utc(now))
                .query((row, number) -> new Withdrawn(row.getString("name"), row.getString("role"),
                        row.getString("email"), row.getString("kakao_id"), Rows.instant(row, "suspended_until"),
                        row.getBoolean("suspended")))
                .single();
        String emailHash = bans.emailHash(user.email());
        String kakaoHash = user.kakaoId() == null ? null : bans.kakaoHash(user.kakaoId());

        var open = jdbc.sql("""
                SELECT id, thread_id, call_id FROM reports
                WHERE target_user_id = :userId AND status = 'OPEN' ORDER BY id FOR UPDATE
                """)
                .param("userId", userId)
                .query((row, number) -> new Source(row.getLong("id"), row.getObject("thread_id", Long.class),
                        row.getObject("call_id", Long.class)))
                .list();
        for (Source report : open) {
            var evidence = report.threadId() != null
                    ? new ReportEvidence(messages(report.threadId()), null)
                    : new ReportEvidence(null, call(report.callId()));
            jdbc.sql("""
                    UPDATE reports SET target_user_id = NULL, thread_id = NULL, call_id = NULL,
                        target_withdrawn_at = :now, target_name = :name, target_role = :role,
                        target_email_hash = :emailHash, target_kakao_hash = :kakaoHash, evidence = :evidence::jsonb
                    WHERE id = :id
                    """)
                    .param("now", Rows.utc(now))
                    .param("name", user.name())
                    .param("role", user.role())
                    .param("emailHash", emailHash)
                    .param("kakaoHash", kakaoHash)
                    .param("evidence", mapper.writeValueAsString(evidence))
                    .param("id", report.id())
                    .update();
        }

        // 내가 쓴 신고와, 내가 신고당한 처리된 신고.
        var removed = new ArrayList<>(jdbc.sql(
                        "SELECT id FROM reports WHERE reporter_id = :userId OR target_user_id = :userId FOR UPDATE")
                .param("userId", userId)
                .query(Long.class)
                .list());
        jdbc.sql("DELETE FROM admin_audit_logs WHERE target_type = 'USER' AND target_id = :userId")
                .param("userId", userId)
                .update();
        if (!removed.isEmpty()) {
            jdbc.sql("DELETE FROM admin_audit_logs WHERE target_type = 'REPORT' AND target_id IN (:ids)")
                    .param("ids", removed)
                    .update();
            jdbc.sql("DELETE FROM reports WHERE id IN (:ids)").param("ids", removed).update();
        }

        if (user.suspended()) {
            Instant until = user.suspendedUntil() != null ? user.suspendedUntil()
                    : now.atZone(ZoneOffset.UTC).plusYears(1).toInstant();
            bans.add(SignupBans.Kind.EMAIL, emailHash, until);
            if (kakaoHash != null) {
                bans.add(SignupBans.Kind.KAKAO, kakaoHash, until);
            }
        }
    }

    private List<ReportEvidence.Message> messages(long threadId) {
        return jdbc.sql("""
                SELECT m.id, m.sender_id = t.member_id AS from_member, m.text, v.file_name, m.created_at
                FROM feedback_messages m
                JOIN feedback_threads t ON t.id = m.thread_id
                LEFT JOIN videos v ON v.id = m.video_id
                WHERE m.thread_id = :threadId ORDER BY m.id
                """)
                .param("threadId", threadId)
                .query((row, number) -> new ReportEvidence.Message(row.getLong("id"),
                        row.getBoolean("from_member") ? Role.MEMBER : Role.TRAINER, row.getString("text"),
                        row.getString("file_name"), Rows.instant(row, "created_at")))
                .list();
    }

    private ReportEvidence.Call call(long callId) {
        return jdbc.sql("SELECT created_at, connected_at, ended_at FROM calls WHERE id = :id")
                .param("id", callId)
                .query((row, number) -> new ReportEvidence.Call(Rows.instant(row, "created_at"),
                        Rows.instant(row, "connected_at"), Rows.instant(row, "ended_at")))
                .single();
    }

    private record Withdrawn(String name, String role, String email, String kakaoId, Instant suspendedUntil,
                             boolean suspended) {}

    private record Source(long id, Long threadId, Long callId) {}
}
