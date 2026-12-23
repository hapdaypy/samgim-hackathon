package com.samgim.trainer;

import java.util.List;

import com.samgim.common.Exercise;

record TrainerResponse(long id, String name, String photoUrl, String bio, String certification,
                       List<Exercise> specialties, CallStatus callStatus, Integer callPrice, int callMinutes,
                       Integer feedbackPrice, int feedbackAnswerLimit) {}
