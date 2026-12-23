package com.samgim.inbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.samgim.analysis.AnalysisSummary;
import com.samgim.analysis.Level;
import com.samgim.common.Exercise;
import com.samgim.user.UserSummary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class InboxReader {
    private static final String ITEMS = """
            SELECT item.*, member.name AS member_name, a.exercise, a.overall_level, v.file_name
            FROM (
                SELECT 'AUTO_CALL' AS kind, assignment.id, r.member_id,
                       CASE assignment.status WHEN 'PENDING' THEN 'NEW' ELSE assignment.status END AS status,
                       r.message AS text, r.analysis_id, CAST(NULL AS bigint) AS video_id,
                       CAST(NULL AS int) AS answer_limit, c.id AS call_id,
                       assignment.assigned_at AS requested_at, assignment.expires_at
                FROM call_assignments assignment
                JOIN call_requests r ON r.id = assignment.call_request_id
                LEFT JOIN calls c ON c.call_request_id = r.id AND assignment.status = 'ACCEPTED'
                WHERE assignment.trainer_id = :trainerId
                  AND assignment.status IN ('PENDING', 'ACCEPTED', 'DECLINED')
                UNION ALL
                SELECT 'DIRECT_CALL', r.id, r.member_id,
                       CASE r.status WHEN 'WAITING' THEN 'NEW' WHEN 'TRAINER_READY' THEN 'READY' ELSE r.status END,
                       r.message, r.analysis_id, NULL, NULL, c.id, r.requested_at,
                       CASE r.status WHEN 'TRAINER_READY' THEN r.ready_expires_at ELSE r.expires_at END
                FROM call_requests r
                LEFT JOIN calls c ON c.call_request_id = r.id
                WHERE r.trainer_id = :trainerId
                  AND r.status IN ('WAITING', 'TRAINER_READY', 'ACCEPTED', 'DECLINED')
                UNION ALL
                SELECT 'FEEDBACK', t.id, t.member_id,
                       CASE t.status WHEN 'REQUESTED' THEN 'NEW' WHEN 'DECLINED' THEN 'DECLINED' ELSE 'ACCEPTED' END,
                       (SELECT m.text FROM feedback_messages m WHERE m.thread_id = t.id ORDER BY m.id LIMIT 1),
                       (SELECT m.analysis_id FROM feedback_messages m
                        WHERE m.thread_id = t.id AND m.analysis_id IS NOT NULL ORDER BY m.id LIMIT 1),
                       (SELECT m.video_id FROM feedback_messages m
                        WHERE m.thread_id = t.id AND m.video_id IS NOT NULL ORDER BY m.id LIMIT 1),
                       t.answer_limit, NULL, t.created_at,
                       CASE t.status WHEN 'REQUESTED' THEN t.created_at + make_interval(secs => :feedbackLifetime) END
                FROM feedback_threads t
                WHERE t.trainer_id = :trainerId
                  AND t.status IN ('REQUESTED', 'WAITING_ANSWER', 'ANSWERED', 'CLOSED', 'DECLINED')
            ) item
            JOIN users member ON member.id = item.member_id
            -- 승인이 취소된 트레이너에게는 첨부한 측정 결과의 요약도 보이지 않는다.
            LEFT JOIN analyses a ON a.id = item.analysis_id
                AND EXISTS (SELECT 1 FROM trainer_profiles p
                            WHERE p.user_id = :trainerId AND p.approval_status = 'APPROVED')
            LEFT JOIN videos v ON v.id = item.video_id
            """;

    /** 수락 전 피드백 요청의 유효 기간. */
    public static final Duration FEEDBACK_REQUEST_LIFETIME = Duration.ofDays(7);

    private final JdbcClient jdbc;

    InboxReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<InboxItem> find(long trainerId, InboxKind kind, long id) {
        return jdbc.sql(ITEMS + "WHERE item.kind = :kind AND item.id = :id")
                .param("trainerId", trainerId)
                .param("feedbackLifetime", FEEDBACK_REQUEST_LIFETIME.toSeconds())
                .param("kind", kind.name())
                .param("id", id)
                .query((row, number) -> toItem(row))
                .optional();
    }

    /** status와 after가 null이면 거르지 않는다. */
    List<InboxItem> list(long trainerId, InboxStatus status, InboxCursor after, int limit) {
        String sql = ITEMS + "WHERE true"
                + (status == null ? "" : " AND item.status = :status")
                + (after == null ? "" : """
                         AND (item.requested_at < :time OR (item.requested_at = :time
                              AND (item.kind COLLATE "C" > :kind
                                   OR (item.kind COLLATE "C" = :kind AND item.id < :id))))
                        """)
                + " ORDER BY item.requested_at DESC, item.kind COLLATE \"C\", item.id DESC LIMIT :limit";
        var statement = jdbc.sql(sql).param("trainerId", trainerId).param("limit", limit)
                .param("feedbackLifetime", FEEDBACK_REQUEST_LIFETIME.toSeconds());
        if (status != null) {
            statement = statement.param("status", status.name());
        }
        if (after != null) {
            statement = statement.param("time", after.requestedAt().atOffset(ZoneOffset.UTC))
                    .param("kind", after.kind().name())
                    .param("id", after.id());
        }
        return statement.query((row, number) -> toItem(row)).list();
    }

    private static InboxItem toItem(ResultSet row) throws SQLException {
        var analysisId = row.getObject("analysis_id", Long.class);
        var analysis = analysisId == null || row.getString("exercise") == null ? null : new AnalysisSummary(analysisId,
                Exercise.valueOf(row.getString("exercise")), Level.valueOf(row.getString("overall_level")));
        var videoId = row.getObject("video_id", Long.class);
        var video = videoId == null ? null : new InboxItem.Video(videoId, row.getString("file_name"));
        return new InboxItem(InboxKind.valueOf(row.getString("kind")), row.getLong("id"),
                new UserSummary(row.getLong("member_id"), row.getString("member_name")),
                InboxStatus.valueOf(row.getString("status")), row.getString("text"), analysis, video,
                row.getObject("answer_limit", Integer.class), row.getObject("call_id", Long.class),
                instant(row, "requested_at"), instant(row, "expires_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
