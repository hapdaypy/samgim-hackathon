package com.samgim.call;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface CallAssignmentRepository extends JpaRepository<CallAssignment, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from CallAssignment a where a.id = :id")
    Optional<CallAssignment> findForUpdate(long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from CallAssignment a
            where a.callRequestId = :requestId and a.status = com.samgim.call.AssignmentStatus.PENDING
            """)
    Optional<CallAssignment> findPendingForUpdate(long requestId);

    boolean existsByTrainerIdAndStatus(long trainerId, AssignmentStatus status);
}
