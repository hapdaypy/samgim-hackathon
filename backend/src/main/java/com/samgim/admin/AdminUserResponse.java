package com.samgim.admin;

import java.time.Instant;

import com.samgim.common.Role;
import com.samgim.user.AccountStatus;

record AdminUserResponse(long id, String email, String name, Role role, String photoUrl, AccountStatus accountStatus,
                         Instant suspendedAt, Instant suspendedUntil, String suspensionReason, Instant createdAt) {}
