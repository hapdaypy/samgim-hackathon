package com.samgim.chat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

import com.samgim.analysis.AnalysisDirectory;
import com.samgim.common.CallLock;
import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.IdCursor;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.common.Role;
import com.samgim.common.TimeIdCursor;
import com.samgim.credit.CreditLedger;
import com.samgim.review.ReviewRequest;
import com.samgim.review.ReviewWriter;
import com.samgim.trainer.TrainerDirectory;
import com.samgim.user.UserLocks;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ThreadService {
    private final ThreadRepository threads;
    private final MessageRepository messages;
    private final VideoRepository videos;
    private final ThreadReader reader;
    private final UserLocks users;
    private final CallLock lock;
    private final CreditLedger credits;
    private final JdbcClient jdbc;
    private final TrainerDirectory trainers;
    private final AnalysisDirectory analyses;
    private final ReviewWriter reviews;
    private final ApplicationEventPublisher events;

    ThreadService(ThreadRepository threads, MessageRepository messages, VideoRepository videos, ThreadReader reader,
                  UserLocks users, TrainerDirectory trainers, AnalysisDirectory analyses,
                  ReviewWriter reviews, ApplicationEventPublisher events, CallLock lock, CreditLedger credits,
                  JdbcClient jdbc) {
        this.threads = threads;
        this.messages = messages;
        this.videos = videos;
        this.reader = reader;
        this.users = users;
        this.trainers = trainers;
        this.analyses = analyses;
        this.reviews = reviews;
        this.events = events;
        this.lock = lock;
        this.credits = credits;
        this.jdbc = jdbc;
    }

    @Transactional
    Sent create(long memberId, CreateThreadRequest body) {
        var request = body.validated();
        var message = request.message();
        lockUsers(memberId, memberId, request.trainerId());
        users.requireNotSuspended(memberId);

        var previous = previous(memberId, message);
        if (previous != null) {
            requireSameRequest(previous, request);
            return sent(previous, false);
        }
        var terms = trainers.lockTerms(request.trainerId()).orElseThrow(NotFound::create);
        var open = Arrays.stream(ThreadStatus.values()).filter(ThreadStatus::isOpen).toList();
        if (threads.existsByMemberIdAndTrainerIdAndStatusIn(memberId, request.trainerId(), open)) {
            throw new ApiException(HttpStatus.CONFLICT, "THREAD_ALREADY_OPEN", "이 트레이너와 진행 중인 대화가 있습니다.");
        }
        CreditLedger.requirePrice(terms.feedbackPrice(), request.credits());
        checkMemberContent(memberId, message);

        var now = now();
        var thread = threads.save(
                new FeedbackThread(memberId, request.trainerId(), terms.feedbackAnswerLimit(), now));
        var first = messages.saveAndFlush(new FeedbackMessage(thread.id(), memberId, message, now));
        credits.holdForThread(memberId, request.trainerId(), thread.id(), request.credits());
        var sent = sent(first, true);
        notifyTrainerRequest(sent.response().thread(), ChatNotice.Change.CREATED);
        notifyThread(memberId, thread.id());
        return sent;
    }

    @Transactional
    Sent send(long userId, long threadId, SendMessageRequest body) {
        var request = body.validated();
        lockThreadUsers(userId, threadId);
        var thread = threads.findForUpdate(threadId).filter(found -> found.isParticipant(userId))
                .orElseThrow(NotFound::create);

        var previous = previous(userId, request);
        if (previous != null) {
            if (previous.threadId() != threadId) {
                throw reusedMessageId();
            }
            return sent(previous, false);
        }
        thread.requireMessageFrom(userId);
        if (thread.isMember(userId)) {
            checkMemberContent(userId, request);
        } else {
            checkTrainerContent(threadId, request);
        }

        var now = now();
        thread.receiveMessage(userId, now);
        // JdbcClient로 다시 읽기 전에 대화의 변경까지 반영해야 한다.
        var saved = messages.saveAndFlush(new FeedbackMessage(threadId, userId, request, now));
        credits.syncThread(threadId);
        var sent = sent(saved, true);
        notifyMessage(userId, sent.response());
        return sent;
    }

    @Transactional
    ThreadResponse accept(long userId, long threadId) {
        var thread = change(userId, threadId, Role.TRAINER, FeedbackThread::accept);
        credits.threadAccepted(threadId);
        notifyTrainerRequest(thread, ChatNotice.Change.UPDATED);
        notifyBoth(thread);
        return thread;
    }

    @Transactional
    ThreadResponse decline(long userId, long threadId) {
        var thread = change(userId, threadId, Role.TRAINER, FeedbackThread::decline);
        notifyTrainerRequest(thread, ChatNotice.Change.UPDATED);
        notifyThread(thread.member().id(), threadId);
        return thread;
    }

    @Transactional
    ThreadResponse cancel(long userId, long threadId) {
        var thread = change(userId, threadId, Role.MEMBER, FeedbackThread::cancel);
        notifyTrainerRequest(thread, ChatNotice.Change.REMOVED);
        notifyThread(userId, threadId);
        return thread;
    }

    @Transactional
    ThreadResponse requestClose(long userId, long threadId) {
        var requested = new AtomicBoolean();
        var thread = change(userId, threadId, Role.TRAINER,
                (found, now) -> requested.set(found.requestClose(now)));
        if (requested.get()) {
            notifyBoth(thread);
        }
        return thread;
    }

    @Transactional
    ThreadResponse agreeToClose(long userId, long threadId) {
        var thread = change(userId, threadId, Role.MEMBER, FeedbackThread::agreeToClose);
        notifyBoth(thread);
        return thread;
    }

    @Transactional
    ThreadResponse declineToClose(long userId, long threadId) {
        var thread = change(userId, threadId, Role.MEMBER, (found, now) -> found.declineToClose());
        notifyBoth(thread);
        return thread;
    }

    @Transactional
    ThreadResponse end(long userId, long threadId) {
        var thread = change(userId, threadId, Role.MEMBER, FeedbackThread::end);
        notifyBoth(thread);
        return thread;
    }

    @Transactional
    ThreadResponse review(long userId, long threadId, ReviewRequest body) {
        var request = body.validated();
        var thread = change(userId, threadId, Role.MEMBER, (found, now) -> {
            found.requireReviewable();
            reviews.saveForThread(threadId, request);
        });
        notifyBoth(thread);
        return thread;
    }

    @Transactional(readOnly = true)
    CursorPage<ThreadResponse> list(long userId, Role role, String state, Integer size, String cursor) {
        int limit = Cursors.resolveSize(size);
        var after = cursor == null ? null : TimeIdCursor.decode(cursor);
        var found = reader.threads(userId, role, statuses(role, state), after, limit + 1);
        if (found.size() <= limit) {
            return new CursorPage<>(found, null);
        }
        var page = found.subList(0, limit);
        var last = page.getLast();
        return new CursorPage<>(page, new TimeIdCursor(last.lastMessageAt(), last.id()).encode());
    }

    @Transactional(readOnly = true)
    ThreadResponse detail(long userId, long threadId) {
        requireParticipant(userId, threadId);
        return reader.thread(threadId);
    }

    @Transactional(readOnly = true)
    CursorPage<MessageResponse> messages(long userId, long threadId, Integer size, String cursor) {
        int limit = Cursors.resolveSize(size);
        Long beforeId = cursor == null ? null : IdCursor.decode(cursor);
        requireParticipant(userId, threadId);
        var found = reader.messages(threadId, beforeId, limit + 1);
        if (!analyses.visibleTo(userId)) {
            found = found.stream().map(MessageResponse::withoutAnalysis).toList();
        }
        if (found.size() <= limit) {
            return new CursorPage<>(found, null);
        }
        var page = found.subList(0, limit);
        return new CursorPage<>(page, IdCursor.encode(page.getLast().id()));
    }

    /** 수락하지 않은 채 기한이 지난 대화를 끝낸다. 잠근 뒤 다시 확인한다. */
    @Transactional
    void expire(long threadId) {
        lockThreadUsers(null, threadId);
        var thread = threads.findForUpdate(threadId).orElseThrow(NotFound::create);
        if (!thread.expire(now())) {
            return;
        }
        credits.syncThread(threadId);
        events.publishEvent(new ChatNotice.Inbox(thread.trainerId(), threadId, ChatNotice.Change.REMOVED));
        notifyThread(thread.memberId(), threadId);
    }

    private ThreadResponse change(long userId, long threadId, Role required,
                                  BiConsumer<FeedbackThread, Instant> action) {
        lockThreadUsers(userId, threadId);
        var thread = threads.findForUpdate(threadId).filter(found -> found.isParty(userId))
                .orElseThrow(NotFound::create);
        if (thread.isMember(userId) != (required == Role.MEMBER)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다.");
        }
        action.accept(thread, now());
        credits.syncThread(threadId);
        return reader.thread(threadId);
    }

    private void notifyMessage(long senderId, SentMessageResponse sent) {
        var thread = sent.thread();
        // 수락 전의 메시지와 첨부가 있는 메시지는 요청함 항목을 바꿀 수 있다.
        var message = sent.message();
        if (thread.status() == ThreadStatus.REQUESTED || message.video() != null || message.analysis() != null) {
            notifyTrainerRequest(thread, ChatNotice.Change.UPDATED);
        }
        notifyBoth(thread);
        long recipientId = senderId == thread.member().id() ? thread.trainer().id() : thread.member().id();
        events.publishEvent(new ChatNotice.MessageCreated(recipientId, thread.id(), message.id()));
    }

    private void notifyTrainerRequest(ThreadResponse thread, ChatNotice.Change change) {
        events.publishEvent(new ChatNotice.Inbox(thread.trainer().id(), thread.id(), change));
    }

    private void notifyBoth(ThreadResponse thread) {
        notifyThread(thread.trainer().id(), thread.id());
        notifyThread(thread.member().id(), thread.id());
    }

    private void notifyThread(long userId, long threadId) {
        events.publishEvent(new ChatNotice.ThreadUpdated(userId, threadId));
    }

    private void requireParticipant(long userId, long threadId) {
        threads.findById(threadId).filter(found -> found.isParticipant(userId)).orElseThrow(NotFound::create);
    }

    /** 대화의 참여자는 바뀌지 않으므로 잠그기 전에 읽는다. */
    private void lockThreadUsers(Long actorId, long threadId) {
        var parties = jdbc.sql("SELECT member_id, trainer_id FROM feedback_threads WHERE id = :id")
                .param("id", threadId)
                .query((row, number) -> new Long[] {row.getLong("member_id"), row.getLong("trainer_id")})
                .optional()
                .orElseThrow(NotFound::create);
        lockUsers(actorId, parties[0], parties[1]);
    }

    /** actorId는 요청을 보낸 사용자다. 스케줄러면 null이다. */
    private void lockUsers(Long actorId, long memberId, long trainerId) {
        lock.acquire();
        var locked = users.lock(actorId, memberId, trainerId);
        if (actorId != null && !locked.contains(actorId)) {
            throw NotFound.create();
        }
    }

    private void requireSameRequest(FeedbackMessage previous, CreateThreadRequest request) {
        if (messages.existsByThreadIdAndIdLessThan(previous.threadId(), previous.id())) {
            throw reusedMessageId();
        }
        var thread = threads.findById(previous.threadId()).orElseThrow(NotFound::create);
        if (thread.trainerId() != request.trainerId()
                || credits.threadCredits(previous.threadId()) != request.credits()) {
            throw reusedMessageId();
        }
    }

    private FeedbackMessage previous(long senderId, SendMessageRequest request) {
        return messages.findBySenderIdAndClientMessageId(senderId, UUID.fromString(request.clientMessageId()))
                .orElse(null);
    }

    private Sent sent(FeedbackMessage message, boolean created) {
        return new Sent(new SentMessageResponse(reader.message(message.id()), reader.thread(message.threadId())),
                created);
    }

    private void checkMemberContent(long memberId, SendMessageRequest request) {
        if (request.target() != null) {
            throw InvalidInput.field("target", "회원은 장면을 지정할 수 없습니다.");
        }
        if (request.text() == null && request.videoId() == null && request.analysisId() == null) {
            throw InvalidInput.field("text", "내용을 입력하거나 영상이나 측정 결과를 첨부해 주세요.");
        }
        if (request.videoId() != null) {
            boolean usable = videos.findForUpdate(request.videoId())
                    .filter(video -> video.ownerId() == memberId)
                    .isPresent() && !messages.existsByVideoId(request.videoId());
            if (!usable) {
                throw InvalidInput.field("videoId", "첨부할 수 없는 영상입니다.");
            }
        }
        if (request.analysisId() != null && !analyses.isOwnedBy(request.analysisId(), memberId)) {
            throw InvalidInput.field("analysisId", "첨부할 수 없는 측정 결과입니다.");
        }
    }

    private void checkTrainerContent(long threadId, SendMessageRequest request) {
        if (request.videoId() != null) {
            throw InvalidInput.field("videoId", "트레이너는 영상을 첨부할 수 없습니다.");
        }
        if (request.analysisId() != null) {
            throw InvalidInput.field("analysisId", "트레이너는 측정 결과를 첨부할 수 없습니다.");
        }
        if (request.text() == null) {
            throw InvalidInput.field("text", "답변 내용을 입력해 주세요.");
        }
        var target = request.target();
        if (target == null) {
            return;
        }
        if (target.videoId() == null || !messages.existsByThreadIdAndVideoId(threadId, target.videoId())) {
            throw InvalidInput.field("target.videoId", "이 대화에 올라온 영상을 선택해 주세요.");
        }
        int duration = videos.findById(target.videoId()).orElseThrow(NotFound::create).durationMs();
        if (target.timeMs() == null || target.timeMs() < 0 || target.timeMs() > duration) {
            throw InvalidInput.field("target.timeMs", "영상 길이 안의 시각을 입력해 주세요.");
        }
    }

    private static List<ThreadStatus> statuses(Role role, String state) {
        if (state != null && !state.equals("OPEN") && !state.equals("ENDED")) {
            throw InvalidInput.field("state", "OPEN 또는 ENDED를 입력해 주세요.");
        }
        // 트레이너의 목록에는 수락한 대화만 나온다.
        return Arrays.stream(ThreadStatus.values())
                .filter(status -> role == Role.MEMBER
                        || status != ThreadStatus.REQUESTED && !status.isHiddenFromTrainer())
                .filter(status -> state == null || status.isOpen() == state.equals("OPEN"))
                .toList();
    }

    private static ApiException reusedMessageId() {
        return InvalidInput.field("clientMessageId", "이미 사용한 메시지 ID입니다.");
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    record Sent(SentMessageResponse response, boolean created) {}
}
