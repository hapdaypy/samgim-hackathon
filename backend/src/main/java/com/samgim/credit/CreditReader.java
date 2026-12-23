package com.samgim.credit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.samgim.common.TimeIdCursor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class CreditReader {
    private static final String ENTRIES = """
            SELECT e.id, e.kind, e.status, e.credits, e.thread_id, e.call_request_id, e.created_at,
                   trainer.id AS person_id, trainer.name AS person_name
            FROM credit_entries e
            LEFT JOIN users trainer ON trainer.id = e.trainer_id
            """;
    /** total과 pending에 들어가는 기록. */
    private static final String EARNINGS = """
            SELECT e.id, e.kind, e.status, e.credits, e.member_id,
                   CASE e.status WHEN 'DONE' THEN e.settled_at ELSE e.created_at END AS occurred_at
            FROM credit_entries e
            LEFT JOIN feedback_threads t ON t.id = e.thread_id
            WHERE e.trainer_id = :trainerId AND e.kind IN ('CALL', 'CHAT')
              AND (e.status = 'DONE' OR e.status = 'HELD' AND t.status = 'WAITING_ANSWER')
            """;

    private final JdbcClient jdbc;

    CreditReader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    BalanceResponse balance(long memberId) {
        return new BalanceResponse(jdbc.sql("SELECT balance FROM credit_wallets WHERE member_id = :memberId")
                .param("memberId", memberId)
                .query(Long.class)
                .optional()
                .orElse(0L));
    }

    CreditEntryResponse entry(long id) {
        return jdbc.sql(ENTRIES + "WHERE e.id = :id")
                .param("id", id)
                .query((row, number) -> toEntry(row))
                .single();
    }

    Optional<CreditEntryResponse> chargeOf(long memberId, UUID clientChargeId) {
        return jdbc.sql(ENTRIES + "WHERE e.member_id = :memberId AND e.client_charge_id = :clientChargeId")
                .param("memberId", memberId)
                .param("clientChargeId", clientChargeId)
                .query((row, number) -> toEntry(row))
                .optional();
    }

    /** after가 null이면 처음부터 읽는다. */
    List<CreditEntryResponse> entries(long memberId, TimeIdCursor after, int limit) {
        String sql = ENTRIES + "WHERE e.member_id = :memberId"
                + (after == null ? "" : " AND (e.created_at, e.id) < (:time, :id)")
                + " ORDER BY e.created_at DESC, e.id DESC LIMIT :limit";
        var statement = jdbc.sql(sql).param("memberId", memberId).param("limit", limit);
        if (after != null) {
            statement = statement.param("time", after.time().atOffset(ZoneOffset.UTC)).param("id", after.id());
        }
        return statement.query((row, number) -> toEntry(row)).list();
    }

    EarningsResponse earnings(long trainerId) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(credits) FILTER (WHERE status = 'DONE'), 0) AS total,
                       COALESCE(SUM(credits) FILTER (WHERE status = 'HELD'), 0) AS pending
                FROM (%s) earning
                """.formatted(EARNINGS))
                .param("trainerId", trainerId)
                .query((row, number) -> new EarningsResponse(row.getLong("total"), row.getLong("pending")))
                .single();
    }

    List<EarningEntryResponse> earningEntries(long trainerId, TimeIdCursor after, int limit) {
        String sql = """
                SELECT earning.*, member.id AS person_id, member.name AS person_name
                FROM (%s) earning
                LEFT JOIN users member ON member.id = earning.member_id
                """.formatted(EARNINGS)
                + (after == null ? "" : " WHERE (earning.occurred_at, earning.id) < (:time, :id)")
                + " ORDER BY earning.occurred_at DESC, earning.id DESC LIMIT :limit";
        var statement = jdbc.sql(sql).param("trainerId", trainerId).param("limit", limit);
        if (after != null) {
            statement = statement.param("time", after.time().atOffset(ZoneOffset.UTC)).param("id", after.id());
        }
        return statement.query((row, number) -> new EarningEntryResponse(row.getLong("id"),
                CreditKind.valueOf(row.getString("kind")), CreditStatus.valueOf(row.getString("status")),
                row.getInt("credits"), person(row),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant())).list();
    }

    private static CreditEntryResponse toEntry(ResultSet row) throws SQLException {
        return new CreditEntryResponse(row.getLong("id"), CreditKind.valueOf(row.getString("kind")),
                CreditStatus.valueOf(row.getString("status")), row.getInt("credits"), person(row),
                row.getObject("thread_id", Long.class), row.getObject("call_request_id", Long.class),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private static CreditEntryResponse.Person person(ResultSet row) throws SQLException {
        var id = row.getObject("person_id", Long.class);
        return id == null ? null : new CreditEntryResponse.Person(id, row.getString("person_name"));
    }
}
