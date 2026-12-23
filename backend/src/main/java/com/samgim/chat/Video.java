package com.samgim.chat;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "videos")
class Video {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private long ownerId;

    @Column(nullable = false, unique = true)
    private String storageKey;

    @Column(nullable = false)
    private String fileName;

    @Column(nullable = false, length = 50)
    private String contentType;

    @Column(nullable = false)
    private int durationMs;

    @Column(nullable = false)
    private long sizeBytes;

    @Column(nullable = false)
    private Instant createdAt;

    protected Video() {}

    Video(long ownerId, String storageKey, String fileName, String contentType, int durationMs, long sizeBytes,
          Instant createdAt) {
        this.ownerId = ownerId;
        this.storageKey = storageKey;
        this.fileName = fileName;
        this.contentType = contentType;
        this.durationMs = durationMs;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
    }

    long id() {
        return id;
    }

    long ownerId() {
        return ownerId;
    }

    String storageKey() {
        return storageKey;
    }

    String fileName() {
        return fileName;
    }

    String contentType() {
        return contentType;
    }

    int durationMs() {
        return durationMs;
    }

    long sizeBytes() {
        return sizeBytes;
    }
}
