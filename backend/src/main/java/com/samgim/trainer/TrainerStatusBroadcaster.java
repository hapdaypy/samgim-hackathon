package com.samgim.trainer;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import com.samgim.realtime.Connections;
import com.samgim.realtime.EventExecutor;
import com.samgim.realtime.PresenceChanged;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class TrainerStatusBroadcaster {
    private final TrainerRepository trainers;
    private final CallStatusResolver callStatuses;
    private final Connections connections;
    private final EventExecutor executor;
    // EventExecutor의 스레드에서만 읽고 쓴다.
    private final Map<Long, CallStatus> lastSent = new HashMap<>();

    TrainerStatusBroadcaster(TrainerRepository trainers, CallStatusResolver callStatuses, Connections connections,
                             EventExecutor executor) {
        this.trainers = trainers;
        this.callStatuses = callStatuses;
        this.connections = connections;
        this.executor = executor;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void statusMayHaveChanged(TrainerStatusTrigger trigger) {
        executor.execute(() -> broadcastIfChanged(trigger.trainerId()));
    }

    @EventListener
    void presenceChanged(PresenceChanged presence) {
        executor.execute(() -> broadcastIfChanged(presence.userId()));
    }

    private void broadcastIfChanged(long userId) {
        var visible = trainers.findVisible(userId, Instant.now());
        if (visible.isEmpty()) {
            // 보이던 트레이너가 승인 취소나 정지로 빠지면 한 번만 OFFLINE을 알린다.
            var previous = lastSent.remove(userId);
            if (previous != null && previous != CallStatus.OFFLINE) {
                connections.broadcast("TRAINER_STATUS_CHANGED", new StatusChanged(userId, CallStatus.OFFLINE));
            }
            return;
        }
        var status = callStatuses.snapshot().resolve(userId, visible.get().isAvailable());
        if (status != lastSent.get(userId)) {
            connections.broadcast("TRAINER_STATUS_CHANGED", new StatusChanged(userId, status));
            lastSent.put(userId, status);
        }
    }

    private record StatusChanged(long trainerId, CallStatus callStatus) {}
}
