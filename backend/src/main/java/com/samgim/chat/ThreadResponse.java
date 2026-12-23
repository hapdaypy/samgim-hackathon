package com.samgim.chat;

import java.time.Instant;

import com.samgim.common.Role;
import com.samgim.credit.Payment;
import com.samgim.review.Review;
import com.samgim.trainer.TrainerSummary;
import com.samgim.user.UserSummary;

record ThreadResponse(long id, TrainerSummary trainer, UserSummary member, ThreadStatus status, int answerLimit,
                      int answersUsed, Instant closeRequestedAt, CloseReason closeReason, LastMessage lastMessage,
                      Instant lastMessageAt, Instant createdAt, Review review, Payment payment) {

    record LastMessage(Role senderRole, String text) {}
}
