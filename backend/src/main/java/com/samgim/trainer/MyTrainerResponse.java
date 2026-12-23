package com.samgim.trainer;

import java.util.List;

import com.samgim.common.Exercise;

record MyTrainerResponse(long id, String name, String photoUrl, String bio, String certification,
                         List<Exercise> specialties, CallStatus callStatus, Integer callPrice, int callMinutes,
                         Integer feedbackPrice, int feedbackAnswerLimit, boolean available,
                         ApprovalStatus approvalStatus, String rejectionReason, String applicationCode) {
    static MyTrainerResponse of(TrainerResponse trainer, TrainerProfile profile) {
        return new MyTrainerResponse(trainer.id(), trainer.name(), trainer.photoUrl(), trainer.bio(),
                trainer.certification(), trainer.specialties(), trainer.callStatus(), trainer.callPrice(),
                trainer.callMinutes(), trainer.feedbackPrice(), trainer.feedbackAnswerLimit(), profile.isAvailable(),
                profile.getApprovalStatus(), profile.getRejectionReason(), profile.getApplicationCode());
    }
}
