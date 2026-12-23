package com.samgim.trainer;

import java.util.List;

import com.samgim.common.Exercise;

record TrainerResponse(long id, String name, String bio, List<Exercise> specialties, CallStatus callStatus) {}
