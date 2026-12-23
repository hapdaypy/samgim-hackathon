package com.samgim.call;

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
import com.samgim.common.TimeIdCursor;
import com.samgim.credit.Payment;
import com.samgim.media.MediaUrls;
import com.samgim.trainer.TrainerSummary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class CallRequestReader {
    private static final String REQUESTS = """
            SELECT r.id, r.mode, r.status, r.exercise, r.message, r.requested_at, r.expires_at, r.ready_expires_at,
                   trainer.id AS trainer_id, trainer.name AS trainer_name, profile.photo_key,
                   a.id AS analysis_id, a.exercise AS analysis_exercise, a.overall_level, c.id AS call_id,
                   payment.credits AS payment_credits, payment.status AS payment_status
            FROM call_requests r
            LEFT JOIN call_assignments assignment
                   ON assignment.call_request_id = r.id AND assignment.status IN ('PENDING', 'ACCEPTED')
            LEFT JOIN users trainer ON trainer.id = COALESCE(r.trainer_id, assignment.trainer_id)
            LEFT JOIN trainer_profiles profile ON profile.user_id = trainer.id
            LEFT JOIN analyses a ON a.id = r.analysis_id
            LEFT JOIN calls c ON c.call_request_id = r.id
            LEFT JOIN credit_entries payment ON payment.call_request_id = r.id
            """;

    private final JdbcClient jdbc;
    private final MediaUrls urls;

    CallRequestReader(JdbcClient jdbc, MediaUrls urls) {
        this.jdbc = jdbc;
        this.urls = urls;
    }

    Optional<CallRequestResponse> find(long requestId) {
        return jdbc.sql(REQUESTS + "WHERE r.id = :id")
                .param("id", requestId)
                .query((row, number) -> toResponse(row))
                .optional();
    }

    /** status와 after가 null이면 거르지 않는다. */
    List<CallRequestResponse> list(long memberId, CallRequestStatus status, TimeIdCursor after, int limit) {
        String sql = REQUESTS + "WHERE r.member_id = :memberId"
                + (status == null ? "" : " AND r.status = :status")
                + (after == null ? "" : " AND (r.requested_at, r.id) < (:time, :id)")
                + " ORDER BY r.requested_at DESC, r.id DESC LIMIT :limit";
        var statement = jdbc.sql(sql).param("memberId", memberId).param("limit", limit);
        if (status != null) {
            statement = statement.param("status", status.name());
        }
        if (after != null) {
            statement = statement.param("time", after.time().atOffset(ZoneOffset.UTC)).param("id", after.id());
        }
        return statement.query((row, number) -> toResponse(row)).list();
    }

    private CallRequestResponse toResponse(ResultSet row) throws SQLException {
        var status = CallRequestStatus.valueOf(row.getString("status"));
        var trainerId = row.getObject("trainer_id", Long.class);
        var trainer = trainerId == null ? null : new TrainerSummary(trainerId, row.getString("trainer_name"),
                urls.photo(row.getString("photo_key")));
        var analysisId = row.getObject("analysis_id", Long.class);
        var analysis = analysisId == null ? null : new AnalysisSummary(analysisId,
                Exercise.valueOf(row.getString("analysis_exercise")), Level.valueOf(row.getString("overall_level")));
        String exercise = row.getString("exercise");
        return new CallRequestResponse(row.getLong("id"), CallMode.valueOf(row.getString("mode")), status, trainer,
                exercise == null ? null : Exercise.valueOf(exercise), row.getString("message"), analysis,
                row.getObject("call_id", Long.class), instant(row, "requested_at"), instant(row, "expires_at"),
                status == CallRequestStatus.TRAINER_READY ? instant(row, "ready_expires_at") : null,
                Payment.from(row));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
