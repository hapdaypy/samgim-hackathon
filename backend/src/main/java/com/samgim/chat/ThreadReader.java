package com.samgim.chat;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.samgim.analysis.AnalysisSummary;
import com.samgim.analysis.Level;
import com.samgim.common.Exercise;
import com.samgim.common.NotFound;
import com.samgim.common.Role;
import com.samgim.common.TimeIdCursor;
import com.samgim.credit.Payment;
import com.samgim.media.MediaUrls;
import com.samgim.review.Review;
import com.samgim.trainer.TrainerSummary;
import com.samgim.user.UserSummary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class ThreadReader {
    private static final String THREADS = """
            SELECT t.id, t.status, t.answer_limit, t.answers_used, t.close_requested_at, t.close_reason,
                   t.last_message_at, t.created_at, t.member_id, t.trainer_id,
                   member.name AS member_name, trainer.name AS trainer_name, profile.photo_key,
                   latest.sender_id, latest.text,
                   payment.credits AS payment_credits, payment.status AS payment_status,
            """ + Review.COLUMNS + """
            FROM feedback_threads t
            JOIN users member ON member.id = t.member_id
            JOIN users trainer ON trainer.id = t.trainer_id
            LEFT JOIN trainer_profiles profile ON profile.user_id = t.trainer_id
            LEFT JOIN reviews review ON review.thread_id = t.id
            LEFT JOIN credit_entries payment ON payment.thread_id = t.id
            LEFT JOIN LATERAL (
                SELECT sender_id, text FROM feedback_messages
                WHERE thread_id = t.id ORDER BY id DESC LIMIT 1
            ) latest ON true
            """;
    private static final String MESSAGES = """
            SELECT m.id, m.sender_id = t.member_id AS from_member, m.text, m.target_video_id, m.target_time_ms,
                   m.created_at, v.id AS video_id, v.file_name, v.duration_ms,
                   a.id AS analysis_id, a.exercise, a.overall_level
            FROM feedback_messages m
            JOIN feedback_threads t ON t.id = m.thread_id
            LEFT JOIN videos v ON v.id = m.video_id
            LEFT JOIN analyses a ON a.id = m.analysis_id
            """;

    private final JdbcClient jdbc;
    private final MediaUrls urls;

    ThreadReader(JdbcClient jdbc, MediaUrls urls) {
        this.jdbc = jdbc;
        this.urls = urls;
    }

    ThreadResponse thread(long threadId) {
        return findThread(threadId).orElseThrow(NotFound::create);
    }

    /** 커밋 뒤 알림용. 그 사이에 탈퇴로 지워졌으면 비어 있다. */
    Optional<ThreadResponse> findThread(long threadId) {
        return jdbc.sql(THREADS + "WHERE t.id = :id")
                .param("id", threadId)
                .query((row, number) -> toThread(row))
                .optional();
    }

    /** after가 null이면 처음부터 읽는다. */
    List<ThreadResponse> threads(long userId, Role role, List<ThreadStatus> statuses, TimeIdCursor after, int limit) {
        String sql = THREADS + (role == Role.MEMBER ? "WHERE t.member_id = :userId" : "WHERE t.trainer_id = :userId")
                + " AND t.status IN (:statuses)"
                + (after == null ? "" : " AND (t.last_message_at, t.id) < (:time, :id)")
                + " ORDER BY t.last_message_at DESC, t.id DESC LIMIT :limit";
        var statement = jdbc.sql(sql)
                .param("userId", userId)
                .param("statuses", statuses.stream().map(Enum::name).toList())
                .param("limit", limit);
        if (after != null) {
            statement = statement.param("time", after.time().atOffset(ZoneOffset.UTC)).param("id", after.id());
        }
        return statement.query((row, number) -> toThread(row)).list();
    }

    MessageResponse message(long messageId) {
        return findMessage(messageId).orElseThrow(NotFound::create);
    }

    Optional<MessageResponse> findMessage(long messageId) {
        return jdbc.sql(MESSAGES + "WHERE m.id = :id")
                .param("id", messageId)
                .query((row, number) -> toMessage(row))
                .optional();
    }

    /** beforeId가 null이면 가장 최신 메시지부터 읽는다. */
    List<MessageResponse> messages(long threadId, Long beforeId, int limit) {
        String sql = MESSAGES + "WHERE m.thread_id = :threadId"
                + (beforeId == null ? "" : " AND m.id < :beforeId")
                + " ORDER BY m.id DESC LIMIT :limit";
        var statement = jdbc.sql(sql).param("threadId", threadId).param("limit", limit);
        if (beforeId != null) {
            statement = statement.param("beforeId", beforeId);
        }
        return statement.query((row, number) -> toMessage(row)).list();
    }

    private ThreadResponse toThread(ResultSet row) throws SQLException {
        long memberId = row.getLong("member_id");
        var trainer = new TrainerSummary(row.getLong("trainer_id"), row.getString("trainer_name"),
                urls.photo(row.getString("photo_key")));
        var latest = new ThreadResponse.LastMessage(row.getLong("sender_id") == memberId ? Role.MEMBER : Role.TRAINER,
                row.getString("text"));
        String closeReason = row.getString("close_reason");
        return new ThreadResponse(row.getLong("id"), trainer,
                new UserSummary(memberId, row.getString("member_name")),
                ThreadStatus.valueOf(row.getString("status")), row.getInt("answer_limit"), row.getInt("answers_used"),
                instant(row, "close_requested_at"),
                closeReason == null ? null : CloseReason.valueOf(closeReason), latest,
                instant(row, "last_message_at"), instant(row, "created_at"), Review.from(row), Payment.from(row));
    }

    private MessageResponse toMessage(ResultSet row) throws SQLException {
        var videoId = row.getObject("video_id", Long.class);
        var analysisId = row.getObject("analysis_id", Long.class);
        var targetVideoId = row.getObject("target_video_id", Long.class);

        MessageResponse.Video attached = null;
        if (videoId != null) {
            var signed = urls.video(videoId);
            attached = new MessageResponse.Video(videoId, row.getString("file_name"), row.getInt("duration_ms"),
                    signed.url(), signed.expiresAt());
        }
        var analysis = analysisId == null ? null : new AnalysisSummary(analysisId,
                Exercise.valueOf(row.getString("exercise")), Level.valueOf(row.getString("overall_level")));
        var target = targetVideoId == null ? null
                : new MessageResponse.Target(targetVideoId, row.getInt("target_time_ms"));
        return new MessageResponse(row.getLong("id"), row.getBoolean("from_member") ? Role.MEMBER : Role.TRAINER,
                row.getString("text"), attached, analysis, target, instant(row, "created_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
