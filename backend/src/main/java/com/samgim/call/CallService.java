package com.samgim.call;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.samgim.common.CallLock;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.NotFound;
import com.samgim.common.TimeIdCursor;
import com.samgim.credit.CreditLedger;
import com.samgim.realtime.Connections;
import com.samgim.review.ReviewRequest;
import com.samgim.review.ReviewWriter;
import com.samgim.trainer.TrainerStatusTrigger;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CallService {
    private final CallRepository calls;
    private final CallReader reader;
    private final CallLock lock;
    private final CallProperties properties;
    private final ConnectedParticipants connected;
    private final IceServers iceServers;
    private final Connections connections;
    private final ReviewWriter reviews;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final CallUserLocks parties;
    private final CreditLedger credits;

    CallService(CallRepository calls, CallReader reader, CallLock lock, CallProperties properties,
                ConnectedParticipants connected, IceServers iceServers, Connections connections,
                ReviewWriter reviews, JdbcClient jdbc, ApplicationEventPublisher events, CallUserLocks parties,
                CreditLedger credits) {
        this.calls = calls;
        this.reader = reader;
        this.lock = lock;
        this.properties = properties;
        this.connected = connected;
        this.iceServers = iceServers;
        this.connections = connections;
        this.reviews = reviews;
        this.jdbc = jdbc;
        this.events = events;
        this.parties = parties;
        this.credits = credits;
    }

    @Transactional(readOnly = true)
    CursorPage<CallResponse> history(long userId, Integer size, String cursor) {
        int limit = Cursors.resolveSize(size);
        var after = cursor == null ? null : TimeIdCursor.decode(cursor);
        var found = reader.history(userId, after, limit + 1);
        if (found.size() <= limit) {
            return new CursorPage<>(found, null);
        }
        var page = found.subList(0, limit);
        var last = page.getLast();
        return new CursorPage<>(page, new TimeIdCursor(last.endedAt(), last.id()).encode());
    }

    @Transactional(readOnly = true)
    CallResponse detail(long userId, long callId) {
        return reader.find(callId)
                .filter(call -> call.isParticipant(userId))
                .orElseThrow(NotFound::create);
    }

    @Transactional
    CallResponse end(long userId, long callId) {
        lock.acquire();
        parties.call(callId);
        var call = calls.findById(callId)
                .filter(found -> found.memberId() == userId || found.trainerId() == userId)
                .orElseThrow(NotFound::create);
        finish(call, call.memberId() == userId ? EndReason.MEMBER_ENDED : EndReason.TRAINER_ENDED, now());
        calls.flush();
        return reader.find(callId).orElseThrow(NotFound::create);
    }

    /** 통화 상태는 바꾸지 않으므로 이벤트를 보내지 않는다. */
    @Transactional
    CallResponse review(long userId, long callId, ReviewRequest body) {
        var request = body.validated();
        var call = calls.findForUpdate(callId)
                .filter(found -> found.memberId() == userId || found.trainerId() == userId)
                .orElseThrow(NotFound::create);
        if (call.memberId() != userId) {
            throw CallErrors.forbidden();
        }
        if (call.status() != CallStatusValue.ENDED) {
            throw CallErrors.invalidState();
        }
        reviews.saveForCall(callId, request);
        return reader.find(callId).orElseThrow(NotFound::create);
    }

    IceServersResponse iceServers(long userId, long callId) {
        var call = detail(userId, callId);
        if (!call.status().isActive()) {
            throw CallErrors.callEnded();
        }
        return iceServers.create(callId, Instant.now());
    }

    /** 참여자가 아니거나 연결 중이 아니거나 시간이 지났으면 버린다. */
    @Transactional
    void connected(long userId, long callId) {
        lock.acquire();
        parties.call(callId);
        var call = calls.findById(callId).orElse(null);
        if (call == null || call.memberId() != userId && call.trainerId() != userId) {
            return;
        }
        Instant now = now();
        if (call.status() != CallStatusValue.CONNECTING
                || !now.isBefore(call.createdAt().plus(properties.connectTimeout()))) {
            return;
        }
        if (connected.add(callId, userId) == 2) {
            call.connect(now);
            settle(call);
            events.publishEvent(new CallChanged(callId));
        }
    }

    List<Long> unconnectedTooLong() {
        return jdbc.sql("SELECT id FROM calls WHERE status = 'CONNECTING' AND created_at <= :until ORDER BY id")
                .param("until", now().minus(properties.connectTimeout()).atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .list();
    }

    @Transactional
    void failUnconnected(long callId) {
        lock.acquire();
        parties.call(callId);
        var call = calls.findById(callId).orElseThrow(NotFound::create);
        Instant now = now();
        if (call.status() == CallStatusValue.CONNECTING
                && !now.isBefore(call.createdAt().plus(properties.connectTimeout()))) {
            finish(call, EndReason.CONNECT_TIMEOUT, now);
        }
    }

    /** 접속 정보는 메모리에 있으므로 잠그기 전에 걸러 통화마다 잠그지 않는다. */
    List<Long> abandoned() {
        Instant now = now();
        return jdbc.sql("SELECT id, member_id, trainer_id FROM calls WHERE status = 'IN_PROGRESS' ORDER BY id")
                .query((row, number) -> hasLeft(row.getLong("member_id"), now)
                        || hasLeft(row.getLong("trainer_id"), now) ? row.getLong("id") : null)
                .list()
                .stream()
                .filter(id -> id != null)
                .toList();
    }

    @Transactional
    void endAbandoned(long callId) {
        lock.acquire();
        parties.call(callId);
        var call = calls.findById(callId).orElseThrow(NotFound::create);
        Instant now = now();
        if (call.status() == CallStatusValue.IN_PROGRESS
                && (hasLeft(call.memberId(), now) || hasLeft(call.trainerId(), now))) {
            finish(call, EndReason.PEER_LEFT, now);
        }
    }

    private boolean hasLeft(long userId, Instant now) {
        return connections.offlineSince(userId)
                .map(since -> !now.isBefore(since.plus(properties.peerLeftTimeout())))
                .orElse(false);
    }

    void finish(Call call, EndReason reason, Instant now) {
        if (call.end(reason, now)) {
            settle(call);
            connected.remove(call.id());
            events.publishEvent(new CallChanged(call.id()));
            events.publishEvent(new TrainerStatusTrigger(call.trainerId()));
        }
    }

    /** 요청의 상태는 그대로여도 payment가 바뀌면 회원에게 다시 보낸다. */
    private void settle(Call call) {
        if (credits.syncCall(call.callRequestId())) {
            events.publishEvent(new CallNotice.Member(call.memberId(), call.callRequestId()));
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
