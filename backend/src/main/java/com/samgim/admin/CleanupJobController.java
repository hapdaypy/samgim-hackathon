package com.samgim.admin;

import java.time.Duration;
import java.time.Instant;

import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;
import com.samgim.common.TimeIdCursor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** 사람이 처리하는 구글 폼 삭제 작업. */
@RestController
class CleanupJobController {
    private static final String KIND = "FORM_DELETE";
    private static final Duration DUE = Duration.ofDays(7);

    private final JdbcClient jdbc;
    private final AuditLog audit;

    CleanupJobController(JdbcClient jdbc, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/admin/cleanup-jobs")
    CursorPage<Job> list(@RequestParam(required = false) String kind,
                         @RequestParam(required = false) Integer size,
                         @RequestParam(required = false) String cursor) {
        if (kind != null && !kind.equals(KIND)) {
            throw InvalidInput.field("kind", "FORM_DELETE만 조회할 수 있습니다.");
        }
        int limit = Cursors.resolveSize(size);
        var cursors = FilterCursor.of("cleanup-jobs");
        var after = cursors.decodeTime(cursor);
        var statement = jdbc.sql("SELECT id, target, created_at FROM cleanup_jobs WHERE kind = :kind"
                        + (after == null ? "" : " AND (created_at, id) > (:time, :id)")
                        + " ORDER BY created_at, id LIMIT :limit")
                .param("kind", KIND)
                .param("limit", limit + 1);
        if (after != null) {
            statement = statement.param("time", Rows.utc(after.time())).param("id", after.id());
        }
        Instant now = Rows.now();
        var found = statement.query((row, number) -> {
            Instant createdAt = Rows.instant(row, "created_at");
            Instant dueAt = createdAt.plus(DUE);
            return new Job(row.getLong("id"), KIND, row.getString("target"), createdAt, dueAt, now.isAfter(dueAt));
        }).list();
        return Rows.page(found, limit, last -> cursors.encode(new TimeIdCursor(last.createdAt(), last.id())));
    }

    @PostMapping("/admin/cleanup-jobs/{jobId}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void complete(@AuthenticationPrincipal Jwt jwt, @PathVariable long jobId, @RequestBody JsonNode body) {
        Result result = AdminInput.choice(body, "result", Result.class);
        var kind = jdbc.sql("SELECT kind FROM cleanup_jobs WHERE id = :id FOR UPDATE")
                .param("id", jobId)
                .query(String.class)
                .optional()
                .orElse(null);
        if (kind == null) {
            return;
        }
        if (!kind.equals(KIND)) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_JOB_KIND", "폼 삭제 작업이 아니에요.");
        }
        jdbc.sql("DELETE FROM cleanup_jobs WHERE id = :id").param("id", jobId).update();
        // 누구의 것이었는지 남지 않게 작업 ID와 신청 코드는 기록하지 않는다.
        audit.record(Long.parseLong(jwt.getSubject()),
                new AuditLog.Entry("FORM_DELETE_COMPLETED", null, null, null, null, null, result.name()));
    }

    record Job(long id, String kind, String applicationCode, Instant createdAt, Instant dueAt, boolean overdue) {}

    private enum Result {
        DELETED, NOT_FOUND
    }
}
