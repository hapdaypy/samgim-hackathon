package com.samgim.trainer;

import java.util.List;
import java.util.Optional;

import com.samgim.common.Exercise;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface TrainerRepository extends JpaRepository<TrainerProfile, Long> {
    @Query("""
            select p from TrainerProfile p join fetch p.user u
            where u.role = com.samgim.common.Role.TRAINER
              and p.userId > :afterId
              and p.available in :availability
              and (:exercise is null or :exercise member of p.specialties)
            order by p.userId
            """)
    List<TrainerProfile> findPage(long afterId, List<Boolean> availability, Exercise exercise, Pageable page);

    @Query("""
            select p from TrainerProfile p join fetch p.user u
            where p.userId = :userId and u.role = com.samgim.common.Role.TRAINER
            """)
    Optional<TrainerProfile> findTrainer(long userId);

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
