package com.samgim.chat;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "feedback_messages")
class FeedbackMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private long threadId;

    @Column(nullable = false)
    private long senderId;

    @Column(nullable = false)
    private UUID clientMessageId;

    @Column(length = 2000)
    private String text;

    private Long videoId;

    private Long analysisId;

    private Long targetVideoId;

    private Integer targetTimeMs;

    @Column(nullable = false)
    private Instant createdAt;

    protected FeedbackMessage() {}

    FeedbackMessage(long threadId, long senderId, SendMessageRequest request, Instant createdAt) {
        this.threadId = threadId;
        this.senderId = senderId;
        this.clientMessageId = UUID.fromString(request.clientMessageId());
        this.text = request.text();
        this.videoId = request.videoId();
        this.analysisId = request.analysisId();
        if (request.target() != null) {
            this.targetVideoId = request.target().videoId();
            this.targetTimeMs = request.target().timeMs();
        }
        this.createdAt = createdAt;
    }

    long id() {
        return id;
    }

    long threadId() {
        return threadId;
    }
}
