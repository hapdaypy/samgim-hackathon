package com.samgim.call;

import java.time.Instant;

import com.samgim.review.Review;
import com.samgim.trainer.TrainerSummary;
import com.samgim.user.UserSummary;

record CallResponse(long id, CallStatusValue status, TrainerSummary trainer, UserSummary member, Long analysisId,
                    Instant createdAt, Instant connectedAt, Instant endedAt, long durationSeconds,
                    EndReason endReason, Review review) {
    boolean isParticipant(long userId) {
        return member.id() == userId || trainer.id() == userId;
    }
}
