package com.samgim.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.common.Role;
import com.samgim.common.Texts;
import com.samgim.common.TimeIdCursor;
import com.samgim.media.MediaUrls;
import com.samgim.user.AccountStatus;
import com.samgim.user.User;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
class AdminUserService {
    private static final String SUSPENDED = User.suspendedSql("u");
    private static final String USERS = """
            SELECT u.id, u.email, u.name, u.role, u.suspended_at, u.suspended_until, u.suspension_reason,
                   u.created_at, p.photo_key, %s AS suspended
            FROM users u
            LEFT JOIN trainer_profiles p ON p.user_id = u.id AND u.role = 'TRAINER'
            WHERE u.role <> 'ADMIN'
            """.formatted(SUSPENDED);

    private final JdbcClient jdbc;
    private final MediaUrls urls;
    private final ActiveWork activeWork;
    private final AccountSuspension suspension;
    private final AuditLog audit;

    AdminUserService(JdbcClient jdbc, MediaUrls urls, ActiveWork activeWork, AccountSuspension suspension,
                     AuditLog audit) {
        this.jdbc = jdbc;
        this.urls = urls;
        this.activeWork = activeWork;
        this.suspension = suspension;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    Summary summary() {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM reports WHERE status = 'OPEN') AS open_reports,
                       (SELECT count(*) FROM reports) AS total_reports,
                       (SELECT count(*) FROM users u WHERE u.role <> 'ADMIN' AND %s) AS suspended_users
                """.formatted(SUSPENDED))
                .param("now", Rows.utc(Rows.now()))
                .query((row, number) -> new Summary(row.getLong("open_reports"), row.getLong("total_reports"),
                        row.getLong("suspended_users")))
                .single();
    }

    @Transactional(readOnly = true)
    CursorPage<AdminUserResponse> list(AccountStatus status, String email, String role, String q, Integer size,
                                       String cursor) {
        int limit = Cursors.resolveSize(size);
        if (role != null && !role.equals("MEMBER") && !role.equals("TRAINER")) {
            throw InvalidInput.field("role", "MEMBER 또는 TRAINER를 입력해 주세요.");
        }
        String search = null;
        if (q != null) {
            search = q.strip();
            if (search.isEmpty() || Texts.length(search) > 100 || Texts.hasNul(search)) {
                throw InvalidInput.field("q", "검색어는 1자 이상 100자 이하여야 합니다.");
            }
        }
        String address = null;
        if (email != null) {
            if (Texts.hasNul(email)) {
                throw InvalidInput.field("email", "이메일 형식이 아닙니다.");
            }
            address = email.strip().toLowerCase(Locale.ROOT);
        }
        var cursors = FilterCursor.of("users", status, address, role, search);
        var after = cursors.decodeTime(cursor);

        var sql = new StringBuilder(USERS);
        Map<String, Object> params = new HashMap<>();
        if (status != null) {
            sql.append(status == AccountStatus.SUSPENDED ? " AND " : " AND NOT coalesce(").append(SUSPENDED)
                    .append(status == AccountStatus.SUSPENDED ? "" : ", false)");
        }
        if (address != null) {
            sql.append(" AND u.email = :email");
            params.put("email", address);
        }
        if (role != null) {
            sql.append(" AND u.role = :role");
            params.put("role", role);
        }
        if (search != null) {
            sql.append(" AND (u.name ILIKE :q OR u.email ILIKE :q)");
            // LIKE의 기본 이스케이프 문자는 역슬래시다.
            params.put("q", "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (after != null) {
            sql.append(" AND (u.created_at, u.id) < (:time, :id)");
            params.put("time", Rows.utc(after.time()));
            params.put("id", after.id());
        }
        sql.append(" ORDER BY u.created_at DESC, u.id DESC LIMIT :limit");
        var found = jdbc.sql(sql.toString())
                .params(params)
                .param("now", Rows.utc(Rows.now()))
                .param("limit", limit + 1)
                .query((row, number) -> user(row))
                .list();
        return Rows.page(found, limit, last -> cursors.encode(new TimeIdCursor(last.createdAt(), last.id())));
    }

    @Transactional
    AdminUserResponse suspend(long adminId, long userId, JsonNode body) {
        String reason = AdminInput.reason(body);
        Integer days = AdminInput.days(body);
        activeWork.lock(userId);
        if (find(userId).accountStatus() == AccountStatus.SUSPENDED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "이미 정지된 계정이에요.");
        }
        suspension.suspend(userId, days, reason);
        audit.record(adminId, AuditLog.Entry.user("USER_SUSPEND", userId, "ACTIVE", "SUSPENDED", reason));
        return find(userId);
    }

    @Transactional
    Unsuspended unsuspend(long adminId, long userId, JsonNode body) {
        String reason = AdminInput.reason(body);
        // 정지와 같은 순서로 잠근다.
        activeWork.lock(userId);
        if (find(userId).accountStatus() != AccountStatus.SUSPENDED) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "정지된 계정이 아니에요.");
        }
        jdbc.sql("""
                UPDATE users SET account_status = 'ACTIVE', suspended_at = NULL, suspended_until = NULL,
                                 suspension_reason = NULL
                WHERE id = :id
                """)
                .param("id", userId)
                .update();
        audit.record(adminId, AuditLog.Entry.user("USER_UNSUSPEND", userId, "SUSPENDED", "ACTIVE", reason));
        return new Unsuspended(userId, AccountStatus.ACTIVE);
    }

    private AdminUserResponse find(long userId) {
        return jdbc.sql(USERS + " AND u.id = :id")
                .param("id", userId)
                .param("now", Rows.utc(Rows.now()))
                .query((row, number) -> user(row))
                .optional()
                .orElseThrow(NotFound::create);
    }

    /** 기한이 지난 정지는 저장된 상태와 상관없이 정지 정보를 비운다. */
    private AdminUserResponse user(ResultSet row) throws SQLException {
        boolean suspended = row.getBoolean("suspended");
        return new AdminUserResponse(row.getLong("id"), row.getString("email"), row.getString("name"),
                Role.valueOf(row.getString("role")), urls.photo(row.getString("photo_key")),
                suspended ? AccountStatus.SUSPENDED : AccountStatus.ACTIVE,
                suspended ? Rows.instant(row, "suspended_at") : null,
                suspended ? Rows.instant(row, "suspended_until") : null,
                suspended ? row.getString("suspension_reason") : null, Rows.instant(row, "created_at"));
    }

    record Summary(long openReports, long totalReports, long suspendedUsers) {}

    record Unsuspended(long id, AccountStatus accountStatus) {}
}
