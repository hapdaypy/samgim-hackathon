package com.samgim.chat;

enum ThreadStatus {
    REQUESTED, WAITING_ANSWER, ANSWERED, CLOSED, DECLINED, CANCELED;

    boolean isOpen() {
        return this == REQUESTED || this == WAITING_ANSWER || this == ANSWERED;
    }
}
