package com.samgim.call;

import java.time.Instant;

import com.samgim.analysis.AnalysisSummary;
import com.samgim.common.Exercise;
import com.samgim.credit.Payment;
import com.samgim.trainer.TrainerSummary;

record CallRequestResponse(long id, CallMode mode, CallRequestStatus status, TrainerSummary trainer,
                           Exercise exercise, String message, AnalysisSummary analysis, Long callId,
                           Instant requestedAt, Instant expiresAt, Instant readyExpiresAt,
                           Payment payment) {}
