package com.samgim.call;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.samgim.common.TimeIdCursor;
import com.samgim.media.MediaUrls;
import com.samgim.review.Review;
import com.samgim.trainer.TrainerSummary;
import com.samgim.user.UserSummary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class CallReader {
    private static final String CALLS = """
            SELECT c.id, c.status, c.created_at, c.connected_at, c.ended_at, c.end_reason, r.analysis_id,
                   member.id AS member_id, member.name AS member_name,
                   trainer.id AS trainer_id, trainer.name AS trainer_name, profile.photo_key,
            """ + Review.COLUMNS + """
            FROM calls c
            JOIN call_requests r ON r.id = c.call_request_id
            JOIN users member ON member.id = c.member_id
            JOIN users trainer ON trainer.id = c.trainer_id
            JOIN trainer_profiles profile ON profile.user_id = c.trainer_id
            LEFT JOIN reviews review ON review.call_id = c.id
            """;

    private final JdbcClient jdbc;
    private final MediaUrls urls;

    CallReader(JdbcClient jdbc, MediaUrls urls) {
        this.jdbc = jdbc;
        this.urls = urls;
    }

    Optional<CallResponse> find(long callId) {
        return jdbc.sql(CALLS + "WHERE c.id = :id")
                .param("id", callId)
                .query((row, number) -> toResponse(row))
                .optional();
    }

    /** 끝난 통화만. after가 null이면 처음부터다. */
    List<CallResponse> history(long userId, TimeIdCursor after, int limit) {
        String sql = CALLS + "WHERE (c.member_id = :userId OR c.trainer_id = :userId) AND c.status = 'ENDED'"
                + (after == null ? "" : " AND (c.ended_at, c.id) < (:time, :id)")
                + " ORDER BY c.ended_at DESC, c.id DESC LIMIT :limit";
        var statement = jdbc.sql(sql).param("userId", userId).param("limit", limit);
        if (after != null) {
            statement = statement.param("time", after.time().atOffset(ZoneOffset.UTC)).param("id", after.id());
        }
        return statement.query((row, number) -> toResponse(row)).list();
    }

    /** 없거나 끝난 통화면 비어 있다. */
    Optional<CallParticipants> activeParticipants(long callId) {
        return jdbc.sql("""
                SELECT member_id, trainer_id FROM calls
                WHERE id = :id AND status IN ('CONNECTING', 'IN_PROGRESS')
                """)
                .param("id", callId)
                .query((row, number) -> new CallParticipants(row.getLong("member_id"), row.getLong("trainer_id")))
                .optional();
    }

    private CallResponse toResponse(ResultSet row) throws SQLException {
        var trainer = new TrainerSummary(row.getLong("trainer_id"), row.getString("trainer_name"),
                urls.photo(row.getString("photo_key")));
        var member = new UserSummary(row.getLong("member_id"), row.getString("member_name"));
        Instant connectedAt = instant(row, "connected_at");
        Instant endedAt = instant(row, "ended_at");
        long duration = connectedAt == null || endedAt == null ? 0 : Duration.between(connectedAt, endedAt).toSeconds();
        String endReason = row.getString("end_reason");
        return new CallResponse(row.getLong("id"), CallStatusValue.valueOf(row.getString("status")), trainer, member,
                row.getObject("analysis_id", Long.class), instant(row, "created_at"), connectedAt, endedAt, duration,
                endReason == null ? null : EndReason.valueOf(endReason), Review.from(row));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
