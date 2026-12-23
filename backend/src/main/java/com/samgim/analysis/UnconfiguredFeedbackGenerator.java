package com.samgim.analysis;

final class UnconfiguredFeedbackGenerator implements FeedbackGenerator {
    @Override
    public String model() {
        return null;
    }

    @Override
    public Reply generate(Input input) {
        throw new IllegalStateException("LLM 제공사가 설정되지 않았습니다.");
    }
}
