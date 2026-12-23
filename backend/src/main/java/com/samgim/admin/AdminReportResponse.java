package com.samgim.admin;

import java.time.Instant;

import com.samgim.common.Role;

record AdminReportResponse(long id, Person reporter, Person target, Long threadId, ReportedCall call, String reason,
                           String description, String status, String action, String resolutionReason,
                           Instant resolvedAt, Instant createdAt) {

    /** 탈퇴한 대상은 name과 accountStatus(WITHDRAWN)만 있다. */
    record Person(Long id, String name, Role role, String photoUrl, String accountStatus, Instant suspendedUntil,
                  Long reportedCount, Long reportingCount) {}

    record ReportedCall(Long id, Instant createdAt, Instant connectedAt, Instant endedAt) {}
}
