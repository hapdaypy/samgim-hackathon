package com.samgim.trainer;

import java.util.List;

import org.springframework.stereotype.Component;

@Component
class CallStatusResolver {
    // 4·5단계에서 접속 여부와 통화 여부를 함께 반영한다.
    CallStatus resolve(boolean available) {
        return available ? CallStatus.AVAILABLE : CallStatus.OFFLINE;
    }

    List<Boolean> availabilityFor(CallStatus status) {
        List<Boolean> values = List.of(true, false);
        if (status == null) {
            return values;
        }
        return values.stream()
                .filter(available -> resolve(available) == status)
                .toList();
    }
}
