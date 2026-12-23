package com.samgim.call;

import java.util.List;

enum CallStatusValue {
    CONNECTING,
    IN_PROGRESS,
    ENDED,
    FAILED;

    static final List<CallStatusValue> ACTIVE = List.of(CONNECTING, IN_PROGRESS);

    boolean isActive() {
        return ACTIVE.contains(this);
    }
}
