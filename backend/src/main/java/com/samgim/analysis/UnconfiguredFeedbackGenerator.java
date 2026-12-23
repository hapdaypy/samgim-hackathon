package com.samgim.analysis;

final class UnconfiguredFeedbackGenerator implements FeedbackGenerator {
    @Override
    public Output generate(Input input) {
        throw new IllegalStateException("LLM 제공사가 설정되지 않았습니다.");
    }
}
