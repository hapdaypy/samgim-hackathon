package com.samgim;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V7까지의 데이터가 있는 DB에 V8·V9를 적용해 확인한다. */
class FoundationSchemaTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static Connection connection;

    @BeforeAll
    static void migrateWithExistingData() throws SQLException {
        POSTGRES.start();
        flyway().target("7").load().migrate();
        connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        flyway().load().migrate();
    }

    @AfterAll
    static void stop() throws SQLException {
        connection.close();
        POSTGRES.stop();
    }

    @Test
    void createsEveryTableColumnAndIndex() throws SQLException {
        assertThat(strings("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'"))
                .contains("user_agreements", "auth_sessions", "refresh_tokens", "email_verifications",
                        "kakao_tickets", "cleanup_jobs", "reports", "signup_bans", "admin_audit_logs");
        assertThat(columns("users")).contains("kakao_id", "account_status", "suspended_at", "suspended_until",
                "suspension_reason", "warning_reason", "warned_at");
        assertThat(columns("trainer_profiles")).contains("approval_status", "rejection_reason", "application_code",
                "approval_updated_at", "approval_updated_by");
        assertThat(columns("cleanup_jobs")).contains("kind", "target", "running_until", "attempts",
                "next_attempt_at", "created_at");
        assertThat(columns("refresh_tokens")).containsExactlyInAnyOrder(
                "token_hash", "session_id", "parent_hash", "used_at", "revoked_at", "expires_at");
        assertThat(columns("reports")).contains("target_withdrawn_at", "target_name", "target_role",
                "target_email_hash", "target_kakao_hash", "evidence", "resolution_reason", "resolved_by");
        assertThat(strings("SELECT indexname FROM pg_indexes WHERE schemaname = 'public'"))
                .contains("refresh_tokens_session_idx", "email_verifications_email_idx", "reports_thread_unique_idx",
                        "reports_call_unique_idx", "reports_status_idx", "reports_target_idx",
                        "admin_audit_logs_target_idx");
    }

    @Test
    void existingTrainersAreApprovedWithDistinctCodes() throws SQLException {
        var rows = strings("SELECT approval_status || ':' || application_code FROM trainer_profiles");
        assertThat(rows).hasSize(3).doesNotHaveDuplicates()
                .allSatisfy(row -> assertThat(row).matches("APPROVED:[0-9A-F]{10}"));
        assertThat(strings("SELECT DISTINCT account_status FROM users WHERE email LIKE 'member_@%'"))
                .containsExactly("ACTIVE");
    }

    @Test
    void userChecksRejectImpossibleRows() {
        rejected(user("MEMBER", "NULL", "NULL", "ACTIVE", "NULL"));
        rejected(user("ADMIN", "'hash'", "'kakao-1'", "ACTIVE", "NULL"));
        rejected(user("ADMIN", "NULL", "'kakao-2'", "ACTIVE", "NULL"));
        rejected(user("ADMIN", "'hash'", "NULL", "SUSPENDED", "NULL"));
        rejected(user("MEMBER", "'hash'", "NULL", "ACTIVE", "now()"));
        accepted(user("MEMBER", "NULL", "'kakao-3'", "ACTIVE", "NULL"));
        accepted(user("MEMBER", "'hash'", "NULL", "SUSPENDED", "now()"));
        accepted(user("ADMIN", "'hash'", "NULL", "ACTIVE", "NULL"));
    }

    @Test
    void rejectionReasonExistsOnlyForRejectedTrainers() {
        String update = "UPDATE trainer_profiles SET approval_status = '%s', rejection_reason = %s";
        rejected(update.formatted("REJECTED", "NULL"));
        rejected(update.formatted("APPROVED", "'사유'"));
        rejected(update.formatted("PENDING", "'사유'"));
        rejected(update.formatted("UNKNOWN", "NULL"));
    }

    private static String user(String role, String password, String kakao, String status, String until) {
        return """
                INSERT INTO users (email, password_hash, kakao_id, name, role, account_status, suspended_until,
                                   created_at)
                VALUES ('%s@example.com', %s, %s, '이름', '%s', '%s', %s, now())
                """.formatted(UUID.randomUUID(), password, kakao, role, status, until);
    }

    private static void rejected(String sql) {
        assertThatThrownBy(() -> execute(sql)).isInstanceOfSatisfying(SQLException.class,
                exception -> assertThat(exception.getSQLState()).isEqualTo("23514"));
    }

    private static void accepted(String sql) {
        try {
            execute(sql);
        } catch (SQLException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> columns(String table) throws SQLException {
        return strings("SELECT column_name FROM information_schema.columns WHERE table_name = '" + table + "'");
    }

    private static List<String> strings(String sql) throws SQLException {
        var values = new ArrayList<String>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration flyway() {
        return Flyway.configure().dataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
