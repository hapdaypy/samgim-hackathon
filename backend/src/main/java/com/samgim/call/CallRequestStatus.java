package com.samgim.call;

import java.util.List;

enum CallRequestStatus {
    WAITING,
    TRAINER_READY,
    ACCEPTED,
    DECLINED,
    CANCELED,
    TIMED_OUT,
    EXPIRED;

    static final List<CallRequestStatus> OPEN = List.of(WAITING, TRAINER_READY);

    boolean isOpen() {
        return OPEN.contains(this);
    }
}
