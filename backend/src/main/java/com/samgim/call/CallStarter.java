package com.samgim.call;

import java.time.Instant;

import com.samgim.trainer.TrainerStatusTrigger;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
class CallStarter {
    private final CallRepository calls;
    private final ApplicationEventPublisher events;

    CallStarter(CallRepository calls, ApplicationEventPublisher events) {
        this.calls = calls;
        this.events = events;
    }

    boolean isMemberInCall(long memberId) {
        return calls.existsByMemberIdAndStatusIn(memberId, CallStatusValue.ACTIVE);
    }

    boolean isTrainerInCall(long trainerId) {
        return calls.existsByTrainerIdAndStatusIn(trainerId, CallStatusValue.ACTIVE);
    }

    void start(CallRequest request, long trainerId, Instant now) {
        request.finish(CallRequestStatus.ACCEPTED, now);
        var call = calls.saveAndFlush(new Call(request.id(), request.memberId(), trainerId, now));
        events.publishEvent(new CallChanged(call.id()));
        events.publishEvent(new TrainerStatusTrigger(trainerId));
    }
}
