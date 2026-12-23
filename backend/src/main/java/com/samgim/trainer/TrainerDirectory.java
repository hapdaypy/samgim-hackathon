package com.samgim.trainer;

import java.util.OptionalInt;

import org.springframework.stereotype.Component;

@Component
public class TrainerDirectory {
    private final TrainerRepository trainers;

    TrainerDirectory(TrainerRepository trainers) {
        this.trainers = trainers;
    }

    public boolean exists(long trainerId) {
        return trainers.findTrainer(trainerId).isPresent();
    }

    /** 트레이너가 아니면 비어 있다. */
    public OptionalInt feedbackAnswerLimit(long trainerId) {
        return trainers.findTrainer(trainerId)
                .map(profile -> OptionalInt.of(profile.getFeedbackAnswerLimit()))
                .orElseGet(OptionalInt::empty);
    }
}
