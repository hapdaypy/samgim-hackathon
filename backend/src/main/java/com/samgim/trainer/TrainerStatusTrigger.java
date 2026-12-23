package com.samgim.trainer;

/** 트레이너의 통화 상태가 바뀌었을 수 있으니 다시 계산하라는 내부 이벤트. */
public record TrainerStatusTrigger(long trainerId) {}
