package com.samgim.analysis;

import java.time.Instant;
import java.util.Optional;

import com.samgim.common.Exercise;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

interface AnalysisRepository extends JpaRepository<Analysis, Long>, JpaSpecificationExecutor<Analysis> {
    Optional<Analysis> findByIdAndUserId(long id, long userId);

    Optional<Analysis> findFirstByUserIdAndExerciseOrderByCreatedAtDescIdDesc(long userId, Exercise exercise);

    long countByUserIdAndFeedbackModelNotNullAndCreatedAtAfter(long userId, Instant after);
}
