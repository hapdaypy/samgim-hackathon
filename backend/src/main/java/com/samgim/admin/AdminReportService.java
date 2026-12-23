package com.samgim.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.samgim.auth.SignupBans;
import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.common.Role;
import com.samgim.common.TimeIdCursor;
import com.samgim.media.MediaUrls;
import com.samgim.user.User;
import com.samgim.user.UserLocks;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class AdminReportService {
    private static final String REPORTS = """
            SELECT r.*, c.created_at AS call_created_at, c.connected_at, c.ended_at,
                   reporter.name AS reporter_name, reporter.role AS reporter_role,
                   reporter.suspended_until AS reporter_until, %s AS reporter_suspended,
                   reporter_profile.photo_key AS reporter_photo,
                   (SELECT count(*) FROM reports x WHERE x.target_user_id = r.reporter_id) AS reporter_reported,
                   (SELECT count(*) FROM reports x WHERE x.reporter_id = r.reporter_id) AS reporter_reporting,
                   target.name AS live_name, target.role AS live_role, target.suspended_until AS target_until,
                   %s AS target_suspended, target_profile.photo_key AS target_photo,
                   (SELECT count(*) FROM reports x WHERE x.target_user_id = r.target_user_id) AS target_reported,
                   (SELECT count(*) FROM reports x WHERE x.reporter_id = r.target_user_id) AS target_reporting
            FROM reports r
            JOIN users reporter ON reporter.id = r.reporter_id
            LEFT JOIN trainer_profiles reporter_profile ON reporter_profile.user_id = r.reporter_id
            LEFT JOIN users target ON target.id = r.target_user_id
            LEFT JOIN trainer_profiles target_profile ON target_profile.user_id = r.target_user_id
            LEFT JOIN calls c ON c.id = r.call_id
            """.formatted(User.suspendedSql("reporter"), User.suspendedSql("target"));

    private final JdbcClient jdbc;
    private final MediaUrls urls;
    private final ObjectMapper mapper;
    private final ActiveWork activeWork;
    private final AccountSuspension suspension;
    private final SignupBans bans;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;
    private final UserLocks users;

    AdminReportService(JdbcClient jdbc, MediaUrls urls, ObjectMapper mapper, ActiveWork activeWork,
                       AccountSuspension suspension, SignupBans bans, AuditLog audit,
                       ApplicationEventPublisher events, UserLocks users) {
        this.users = users;
        this.jdbc = jdbc;
        this.urls = urls;
        this.mapper = mapper;
        this.activeWork = activeWork;
        this.suspension = suspension;
        this.bans = bans;
        this.audit = audit;
        this.events = events;
    }

    @Transactional(readOnly = true)
    CursorPage<AdminReportResponse> list(String status, Long targetUserId, String targetRole, Integer size,
                                         String cursor) {
        int limit = Cursors.resolveSize(size);
        if (status != null && !status.equals("OPEN") && !status.equals("RESOLVED")) {
            throw InvalidInput.field("status", "OPEN 또는 RESOLVED를 입력해 주세요.");
        }
        if (targetRole != null && !targetRole.equals("MEMBER") && !targetRole.equals("TRAINER")) {
            throw InvalidInput.field("targetRole", "MEMBER 또는 TRAINER를 입력해 주세요.");
        }
        var cursors = FilterCursor.of("reports", status, targetUserId, targetRole);
        var after = cursors.decodeTime(cursor);

        var sql = new StringBuilder(REPORTS).append(" WHERE true");
        Map<String, Object> params = new HashMap<>();
        if (status != null) {
            sql.append(" AND r.status = :status");
            params.put("status", status);
        }
        if (targetUserId != null) {
            sql.append(" AND r.target_user_id = :targetUserId");
            params.put("targetUserId", targetUserId);
        }
        if (targetRole != null) {
            sql.append(" AND coalesce(target.role, r.target_role) = :targetRole");
            params.put("targetRole", targetRole);
        }
        if (after != null) {
            sql.append(" AND (r.created_at, r.id) < (:time, :id)");
            params.put("time", Rows.utc(after.time()));
            params.put("id", after.id());
        }
        sql.append(" ORDER BY r.created_at DESC, r.id DESC LIMIT :limit");
        var found = jdbc.sql(sql.toString())
                .params(params)
                .param("now", Rows.utc(Rows.now()))
                .param("limit", limit + 1)
                .query((row, number) -> report(row))
                .list();
        return Rows.page(found, limit, last -> cursors.encode(new TimeIdCursor(last.createdAt(), last.id())));
    }

    /** 열람 기록을 남기지 못하면 트랜잭션이 실패해 내용도 나가지 않는다. */
    @Transactional
    AdminReportResponse detail(long adminId, long reportId) {
        lockParties(reportId);
        var report = find(reportId);
        audit.record(adminId, AuditLog.Entry.report("REPORT_VIEW", reportId, null, null, null));
        return report;
    }

    @Transactional
    CursorPage<ReportMessage> messages(long adminId, long reportId, Integer size, String cursor) {
        int limit = Cursors.resolveSize(size);
        var cursors = FilterCursor.of("messages", reportId);
        Long beforeId = cursors.decodeId(cursor);
        lockParties(reportId);
        var source = jdbc.sql("SELECT thread_id, call_id, evidence::text AS evidence FROM reports WHERE id = :id")
                .param("id", reportId)
                .query((row, number) -> new Source(row.getObject("thread_id", Long.class),
                        row.getObject("call_id", Long.class), evidence(row.getString("evidence"))))
                .optional()
                .orElseThrow(NotFound::create);
        if (source.callId() != null || source.evidence() != null && source.evidence().call() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "REPORT_NOT_CHAT", "채팅 신고가 아니에요.");
        }
        var found = source.threadId() != null
                ? threadMessages(source.threadId(), beforeId, limit + 1)
                : copiedMessages(source.evidence(), beforeId, limit + 1);
        audit.record(adminId, AuditLog.Entry.report("REPORT_MESSAGES_VIEW", reportId, null, null, null));
        return Rows.page(found, limit, last -> cursors.encode(last.id()));
    }

    @Transactional
    AdminReportResponse resolve(long adminId, long reportId, JsonNode body) {
        Action action = AdminInput.choice(body, "action", Action.class);
        String reason = AdminInput.reason(body);
        if (action != Action.SUSPEND && body.has("days")) {
            throw InvalidInput.field("days", "정지할 때만 기간을 보낼 수 있습니다.");
        }
        Integer days = action == Action.SUSPEND ? AdminInput.days(body) : null;

        var parties = parties(reportId);
        if (parties.targetId() != null) {
            activeWork.lock(parties.targetId(), parties.reporterId());
        } else {
            users.lock(parties.reporterId());
        }
        // 잠그는 사이에 다른 관리자가 처리했거나 대상이 탈퇴했을 수 있어 다시 읽는다.
        var locked = jdbc.sql("""
                SELECT status, target_user_id, target_email_hash, target_kakao_hash
                FROM reports WHERE id = :id FOR UPDATE
                """)
                .param("id", reportId)
                .query((row, number) -> new Locked(row.getString("status"),
                        row.getObject("target_user_id", Long.class), row.getString("target_email_hash"),
                        row.getString("target_kakao_hash")))
                .optional()
                .orElseThrow(AdminReportService::alreadyResolved);
        boolean withdrawn = locked.targetId() == null;
        if (!locked.status().equals("OPEN") || withdrawn && action == Action.WARN) {
            throw alreadyResolved();
        }

        Instant now = Rows.now();
        jdbc.sql("""
                UPDATE reports SET status = 'RESOLVED', action = :action, resolution_reason = :reason,
                                   resolved_by = :adminId, resolved_at = :now
                WHERE id = :id
                """)
                .param("action", action.name())
                .param("reason", reason)
                .param("adminId", adminId)
                .param("now", Rows.utc(now))
                .param("id", reportId)
                .update();
        if (!withdrawn && action == Action.WARN) {
            warn(locked.targetId(), reason, now);
        } else if (!withdrawn && action == Action.SUSPEND && !isSuspended(locked.targetId(), now)) {
            suspension.suspend(locked.targetId(), days, reason);
        }
        audit.record(adminId, AuditLog.Entry.report("REPORT_" + action.name(), reportId, "OPEN", "RESOLVED", reason));

        var response = find(reportId);
        if (withdrawn) {
            if (action == Action.SUSPEND) {
                ban(locked, days == null ? now.atZone(java.time.ZoneOffset.UTC).plusYears(1).toInstant()
                        : now.plus(days, ChronoUnit.DAYS));
            }
            jdbc.sql("DELETE FROM reports WHERE id = :id").param("id", reportId).update();
        }
        return response;
    }

    /** 열람 기록과 처리가 당사자의 탈퇴와 차례로 일어나게, 신고의 당사자를 먼저 잠근다. */
    private void lockParties(long reportId) {
        var parties = parties(reportId);
        users.lock(parties.reporterId(), parties.targetId());
    }

    private Parties parties(long reportId) {
        return jdbc.sql("SELECT reporter_id, target_user_id FROM reports WHERE id = :id")
                .param("id", reportId)
                .query((row, number) -> new Parties(row.getLong("reporter_id"),
                        row.getObject("target_user_id", Long.class)))
                .optional()
                .orElseThrow(NotFound::create);
    }

    private void warn(long userId, String reason, Instant now) {
        jdbc.sql("UPDATE users SET warning_reason = :reason, warned_at = :now WHERE id = :id")
                .param("reason", reason)
                .param("now", Rows.utc(now))
                .param("id", userId)
                .update();
        events.publishEvent(new AccountWarned(userId, reason, now));
    }

    private void ban(Locked report, Instant until) {
        if (report.emailHash() != null) {
            bans.add(SignupBans.Kind.EMAIL, report.emailHash(), until);
        }
        if (report.kakaoHash() != null) {
            bans.add(SignupBans.Kind.KAKAO, report.kakaoHash(), until);
        }
    }

    private boolean isSuspended(long userId, Instant now) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM users u WHERE u.id = :id AND " + User.suspendedSql("u") + ")")
                .param("id", userId)
                .param("now", Rows.utc(now))
                .query(Boolean.class)
                .single();
    }

    private AdminReportResponse find(long reportId) {
        return jdbc.sql(REPORTS + " WHERE r.id = :id")
                .param("id", reportId)
                .param("now", Rows.utc(Rows.now()))
                .query((row, number) -> report(row))
                .optional()
                .orElseThrow(NotFound::create);
    }

    private List<ReportMessage> threadMessages(long threadId, Long beforeId, int limit) {
        String sql = """
                SELECT m.id, m.sender_id = t.member_id AS from_member, m.text, m.target_video_id, m.target_time_ms,
                       m.created_at, v.id AS video_id, v.file_name, v.duration_ms
                FROM feedback_messages m
                JOIN feedback_threads t ON t.id = m.thread_id
                LEFT JOIN videos v ON v.id = m.video_id
                WHERE m.thread_id = :threadId AND m.id < :beforeId
                ORDER BY m.id DESC LIMIT :limit
                """;
        return jdbc.sql(sql)
                .param("threadId", threadId)
                .param("beforeId", beforeId == null ? Long.MAX_VALUE : beforeId)
                .param("limit", limit)
                .query((row, number) -> message(row))
                .list();
    }

    private static List<ReportMessage> copiedMessages(ReportEvidence evidence, Long beforeId, int limit) {
        if (evidence == null || evidence.messages() == null) {
            return List.of();
        }
        return evidence.messages().stream()
                .filter(message -> beforeId == null || message.id() < beforeId)
                .sorted(Comparator.comparingLong(ReportEvidence.Message::id).reversed())
                .limit(limit)
                .map(message -> new ReportMessage(message.id(), message.senderRole(), message.text(),
                        message.videoFileName() == null ? null
                                : new ReportMessage.Video(null, message.videoFileName(), null, null, null),
                        null, message.createdAt()))
                .toList();
    }

    private ReportMessage message(ResultSet row) throws SQLException {
        var videoId = row.getObject("video_id", Long.class);
        ReportMessage.Video video = null;
        if (videoId != null) {
            var signed = urls.video(videoId);
            video = new ReportMessage.Video(videoId, row.getString("file_name"), row.getInt("duration_ms"),
                    signed.url(), signed.expiresAt());
        }
        var targetVideoId = row.getObject("target_video_id", Long.class);
        var target = targetVideoId == null ? null
                : new ReportMessage.Target(targetVideoId, row.getInt("target_time_ms"));
        return new ReportMessage(row.getLong("id"), row.getBoolean("from_member") ? Role.MEMBER : Role.TRAINER,
                row.getString("text"), video, target, Rows.instant(row, "created_at"));
    }

    private AdminReportResponse report(ResultSet row) throws SQLException {
        var reporter = person(row, "reporter", row.getLong("reporter_id"), row.getString("reporter_name"),
                row.getString("reporter_role"));
        var targetId = row.getObject("target_user_id", Long.class);
        var target = targetId == null
                ? new AdminReportResponse.Person(null, row.getString("target_name"), null, null, "WITHDRAWN", null,
                        null, null)
                : person(row, "target", targetId, row.getString("live_name"), row.getString("live_role"));

        AdminReportResponse.ReportedCall call = null;
        var callId = row.getObject("call_id", Long.class);
        if (callId != null) {
            call = new AdminReportResponse.ReportedCall(callId, Rows.instant(row, "call_created_at"),
                    Rows.instant(row, "connected_at"), Rows.instant(row, "ended_at"));
        } else {
            var evidence = evidence(row.getString("evidence"));
            if (evidence != null && evidence.call() != null) {
                call = new AdminReportResponse.ReportedCall(null, evidence.call().createdAt(),
                        evidence.call().connectedAt(), evidence.call().endedAt());
            }
        }
        return new AdminReportResponse(row.getLong("id"), reporter, target, row.getObject("thread_id", Long.class),
                call, row.getString("reason"), row.getString("description"), row.getString("status"),
                row.getString("action"), row.getString("resolution_reason"), Rows.instant(row, "resolved_at"),
                Rows.instant(row, "created_at"));
    }

    private AdminReportResponse.Person person(ResultSet row, String prefix, long id, String name, String role)
            throws SQLException {
        boolean suspended = row.getBoolean(prefix + "_suspended");
        return new AdminReportResponse.Person(id, name, Role.valueOf(role),
                role.equals("TRAINER") ? urls.photo(row.getString(prefix + "_photo")) : null,
                suspended ? "SUSPENDED" : "ACTIVE", suspended ? Rows.instant(row, prefix + "_until") : null,
                row.getLong(prefix + "_reported"), row.getLong(prefix + "_reporting"));
    }

    private ReportEvidence evidence(String json) {
        return json == null ? null : mapper.readValue(json, ReportEvidence.class);
    }

    private static ApiException alreadyResolved() {
        return new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "지금 상태에서는 할 수 없어요. 다시 조회해 주세요.");
    }

    private enum Action {
        DISMISS, WARN, SUSPEND
    }

    private record Source(Long threadId, Long callId, ReportEvidence evidence) {}

    private record Parties(long reporterId, Long targetId) {}

    private record Locked(String status, Long targetId, String emailHash, String kakaoHash) {}
}
