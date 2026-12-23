package com.samgim.chat;

enum ThreadStatus {
    REQUESTED, WAITING_ANSWER, ANSWERED, CLOSED, DECLINED, CANCELED, EXPIRED;

    boolean isOpen() {
        return this == REQUESTED || this == WAITING_ANSWER || this == ANSWERED;
    }

    /** 수락하지 않고 끝난 대화는 트레이너가 볼 수 없다. */
    boolean isHiddenFromTrainer() {
        return this == DECLINED || this == CANCELED || this == EXPIRED;
    }
}
