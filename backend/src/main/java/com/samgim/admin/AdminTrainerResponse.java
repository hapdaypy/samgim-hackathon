package com.samgim.admin;

import java.time.Instant;

import com.samgim.trainer.ApprovalStatus;
import com.samgim.user.AccountStatus;

record AdminTrainerResponse(long id, String name, String applicationCode, ApprovalStatus approvalStatus,
                            String rejectionReason, AccountStatus accountStatus, String certification,
                            Instant createdAt, Instant approvalUpdatedAt) {}
