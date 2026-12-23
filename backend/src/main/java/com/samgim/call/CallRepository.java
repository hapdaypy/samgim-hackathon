package com.samgim.call;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface CallRepository extends JpaRepository<Call, Long> {
    boolean existsByMemberIdAndStatusIn(long memberId, List<CallStatusValue> statuses);

    boolean existsByTrainerIdAndStatusIn(long trainerId, List<CallStatusValue> statuses);
}
