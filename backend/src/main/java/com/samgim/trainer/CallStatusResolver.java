package com.samgim.trainer;

import java.util.Set;

import com.samgim.realtime.Connections;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import static java.util.stream.Collectors.toSet;

@Component
class CallStatusResolver {
    private final Connections connections;
    private final ObjectProvider<TrainerBusySource> busySources;

    CallStatusResolver(Connections connections, ObjectProvider<TrainerBusySource> busySources) {
        this.connections = connections;
        this.busySources = busySources;
    }

    /** 요청마다 한 번 읽어 거르기와 응답에 같은 값을 쓴다. */
    Snapshot snapshot() {
        Set<Long> busy = busySources.stream()
                .flatMap(source -> source.busyTrainerIds().stream())
                .collect(toSet());
        return new Snapshot(connections.onlineUserIds(), busy);
    }

    record Snapshot(Set<Long> online, Set<Long> busy) {
        CallStatus resolve(long trainerId, boolean available) {
            if (busy.contains(trainerId)) {
                return CallStatus.BUSY;
            }
            return available && online.contains(trainerId) ? CallStatus.AVAILABLE : CallStatus.OFFLINE;
        }
    }
}
