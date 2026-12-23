package com.samgim.analysis;

/** 응답은 받았지만 쓸 수 없는 경우. 메시지에 답변 본문을 넣지 않는다. */
final class FeedbackFailure extends Exception {
    private final long inputTokens;
    private final long outputTokens;

    FeedbackFailure(String reason, long inputTokens, long outputTokens) {
        super(reason);
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }

    long inputTokens() {
        return inputTokens;
    }

    long outputTokens() {
        return outputTokens;
    }
}
