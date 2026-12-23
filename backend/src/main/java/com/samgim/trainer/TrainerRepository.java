package com.samgim.trainer;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.samgim.common.Exercise;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface TrainerRepository extends JpaRepository<TrainerProfile, Long> {
    @Query("""
            select p from TrainerProfile p join fetch p.user u
            where u.role = com.samgim.common.Role.TRAINER
              and p.userId > :afterId
              and (:includeBusy = true and p.userId in :busy
                or p.userId not in :busy
                  and (:includeAvailable = true and p.available = true and p.userId in :online
                    or :includeOffline = true and not (p.available = true and p.userId in :online)))
              and (:exercise is null or :exercise member of p.specialties)
              and (:maxCallPrice is null or p.callPrice <= :maxCallPrice)
              and p.approvalStatus = com.samgim.trainer.ApprovalStatus.APPROVED
              and (u.accountStatus = com.samgim.user.AccountStatus.ACTIVE or u.suspendedUntil <= :now)
            order by p.userId
            """)
    List<TrainerProfile> findPage(long afterId, boolean includeBusy, boolean includeAvailable, boolean includeOffline,
                                  Set<Long> busy, Set<Long> online, Exercise exercise, Integer maxCallPrice,
                                  Instant now, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from TrainerProfile p where p.userId = :userId")
    Optional<TrainerProfile> findForUpdate(long userId);

    @Query("""
            select p from TrainerProfile p join fetch p.user u
            where p.userId = :userId and u.role = com.samgim.common.Role.TRAINER
            """)
    Optional<TrainerProfile> findTrainer(long userId);

    /** 회원에게 보이는 트레이너: 승인됐고 정지 중이 아니다. */
    @Query("""
            select p from TrainerProfile p join fetch p.user u
            where p.userId = :userId and u.role = com.samgim.common.Role.TRAINER
              and p.approvalStatus = com.samgim.trainer.ApprovalStatus.APPROVED
              and (u.accountStatus = com.samgim.user.AccountStatus.ACTIVE or u.suspendedUntil <= :now)
            """)
    Optional<TrainerProfile> findVisible(long userId, Instant now);

    @Query("""
            select p.userId as userId, exercise as exercise
            from TrainerProfile p join p.specialties exercise
            where p.userId in :userIds
            """)
    List<Specialty> findSpecialties(List<Long> userIds);

    interface Specialty {
        Long getUserId();
        Exercise getExercise();
    }
}
