package com.samgim.chat;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface MessageRepository extends JpaRepository<FeedbackMessage, Long> {
    Optional<FeedbackMessage> findBySenderIdAndClientMessageId(long senderId, UUID clientMessageId);

    boolean existsByThreadIdAndIdLessThan(long threadId, long id);

    boolean existsByThreadIdAndVideoId(long threadId, long videoId);

    boolean existsByVideoId(long videoId);
}
