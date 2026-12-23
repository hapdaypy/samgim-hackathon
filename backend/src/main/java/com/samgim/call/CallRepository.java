package com.samgim.call;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface CallRepository extends JpaRepository<Call, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from VideoCall c where c.id = :id")
    Optional<Call> findForUpdate(long id);

    boolean existsByMemberIdAndStatusIn(long memberId, List<CallStatusValue> statuses);

    boolean existsByTrainerIdAndStatusIn(long trainerId, List<CallStatusValue> statuses);
}
