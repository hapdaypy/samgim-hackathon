package com.samgim.call;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface CallRequestRepository extends JpaRepository<CallRequest, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CallRequest r where r.id = :id")
    Optional<CallRequest> findForUpdate(long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from CallRequest r
            where r.memberId = :memberId and r.mode = com.samgim.call.CallMode.AUTO and r.status in :statuses
            """)
    Optional<CallRequest> findAutoForUpdate(long memberId, List<CallRequestStatus> statuses);

    Optional<CallRequest> findByMemberIdAndClientRequestId(long memberId, UUID clientRequestId);

    boolean existsByMemberIdAndModeAndStatusIn(long memberId, CallMode mode, List<CallRequestStatus> statuses);

    boolean existsByMemberIdAndTrainerIdAndStatusIn(long memberId, long trainerId, List<CallRequestStatus> statuses);

    boolean existsByTrainerIdAndStatus(long trainerId, CallRequestStatus status);
}
