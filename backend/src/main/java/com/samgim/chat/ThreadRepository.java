package com.samgim.chat;

import java.util.Collection;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface ThreadRepository extends JpaRepository<FeedbackThread, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from FeedbackThread t where t.id = :id")
    Optional<FeedbackThread> findForUpdate(long id);

    boolean existsByMemberIdAndTrainerIdAndStatusIn(long memberId, long trainerId,
                                                    Collection<ThreadStatus> statuses);
}
