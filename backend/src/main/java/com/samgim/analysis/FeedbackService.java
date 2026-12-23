package com.samgim.analysis;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

import com.samgim.common.Exercise;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class FeedbackService {
    private static final Logger log = LoggerFactory.getLogger(FeedbackService.class);
    private static final String REST = "통증이 가라앉을 때까지 이 운동을 쉬어 주세요.";
    private static final String WITHIN_PAIN_FREE = "아프지 않은 범위에서만 움직이고, 계속 아프면 운동을 멈추세요.";
    private static final String KEEP_BALANCE = "같은 속도로 움직이며 좌우 균형을 확인해 보세요.";
    private static final String CHECK_FORM = "거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요.";

    private final FeedbackGenerator generator;
    private final AnalysisProperties analysis;
    private final FeedbackProperties properties;
    private final FeedbackRules rules;
    private final HistoryComparison history;
    private final Notices notices;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    FeedbackService(FeedbackGenerator generator, AnalysisProperties analysis, FeedbackProperties properties,
                    FeedbackRules rules, HistoryComparison history, Notices notices) {
        this.generator = generator;
        this.analysis = analysis;
        this.properties = properties;
        this.rules = rules;
        this.history = history;
        this.notices = notices;
    }

    /** DB 트랜잭션 밖에서 부른다. */
    Generated generate(Source source) {
        var priority = rules.priority(source.readings());
        String summary = FeedbackText.summary(source.exercise(), priority,
                notices.startTiltNoticed(source.startTilt()));
        var comparison = Notices.stopForPain(source.painLevel()) ? null : history.compare(source.exercise(),
                source.analyzerVersion(), source.startedAt(), source.readings(), source.previous());
        var focus = priority.isEmpty() ? null : priority.getFirst();

        if (Notices.stopForPain(source.painLevel())) {
            return template(summary, null, null, REST, comparison);
        }
        if (source.painLevel() != null) {
            return template(summary, null, focus == null ? null : focus(focus,
                    FeedbackText.timed(source.exercise(), focus)), WITHIN_PAIN_FREE, comparison);
        }
        if (focus == null) {
            return template(summary, balancedPraise(source), null, KEEP_BALANCE, comparison);
        }

        var fallback = template(summary, null, focus(focus,
                FeedbackText.timed(source.exercise(), focus) + " 이 항목부터 확인해 보세요."), CHECK_FORM, comparison);
        String model = generator.model();
        if (model == null || source.recentCalls().getAsLong() >= properties.dailyLimit()) {
            return fallback;
        }
        var input = input(source, priority);
        var output = call(input, model);
        if (output == null) {
            return fallback.called(model);
        }
        return new Generated(FeedbackSource.LLM, summary, List.copyOf(output.tips()), new FeedbackDetail(
                output.good(), focus(focus, output.focusText()), comparison, output.accessoryCode()), model,
                FeedbackGenerator.PROMPT_VERSION);
    }

    private FeedbackGenerator.Input input(Source source, List<Reading> priority) {
        var exercise = source.exercise();
        var focus = priority.getFirst();
        var issues = priority.stream().map(reading -> new FeedbackGenerator.Issue(reading.metric(),
                FeedbackText.name(reading.metric()), FeedbackText.phase(reading.phase()), reading.level(),
                FeedbackText.fact(exercise, reading), reading.affectedReps(),
                rules.trend(reading))).toList();
        var steady = source.readings().stream().filter(rules::steady)
                .map(reading -> new FeedbackGenerator.Steady(FeedbackText.name(reading.metric()),
                        FeedbackText.phase(reading.phase()),
                        FeedbackText.steadyFact(exercise, reading.metric(), source.repCount())))
                .toList();
        var candidates = AccessoryExercise.candidates(focus.metric()).stream()
                .map(candidate -> new FeedbackGenerator.Candidate(candidate.name(), candidate.label())).toList();
        return new FeedbackGenerator.Input(exercise, source.repCount(), issues, steady,
                new FeedbackGenerator.Focus(FeedbackText.name(focus.metric()), FeedbackText.phase(focus.phase())),
                rules.depthConsistency(source.depths()), candidates);
    }

    private FeedbackGenerator.Output call(FeedbackGenerator.Input input, String model) {
        long started = System.nanoTime();
        var pending = executor.submit(() -> generator.generate(input));
        try {
            var reply = pending.get(analysis.feedbackTimeout().toNanos(), TimeUnit.NANOSECONDS);
            if (AnswerCheck.accepts(reply.output(), input, properties.bannedWords())) {
                return reply.output();
            }
            logFailure("REJECTED", model, started, reply.inputTokens(), reply.outputTokens());
        } catch (TimeoutException exception) {
            pending.cancel(true);
            logFailure("TIMEOUT", model, started, null, null);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof FeedbackFailure failure) {
                logFailure(failure.getMessage(), model, started, failure.inputTokens(), failure.outputTokens());
            } else {
                // 예외 메시지에는 응답 본문이 들어 있을 수 있어 종류만 남긴다.
                logFailure(exception.getCause().getClass().getSimpleName(), model, started, null, null);
            }
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            logFailure("INTERRUPTED", model, started, null, null);
        }
        return null;
    }

    private static void logFailure(String reason, String model, long started, Long inputTokens, Long outputTokens) {
        log.warn("분석 피드백 생성에 실패했습니다. reason={}, model={}, elapsedMs={}, inputTokens={}, outputTokens={}",
                reason, model, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), inputTokens, outputTokens);
    }

    private String balancedPraise(Source source) {
        if (!source.readings().stream().allMatch(rules::steady)) {
            return null;
        }
        return "측정한 항목이 " + (source.repCount() == 1 ? "이번 동작에서" : "모든 반복에서") + " 균형 기준 안에 있었어요.";
    }

    private static AnalysisResponse.Focus focus(Reading reading, String text) {
        return new AnalysisResponse.Focus(reading.metric(), reading.phase(), text);
    }

    private static Generated template(String summary, String good, AnalysisResponse.Focus focus, String tip,
                                      AnalysisResponse.Comparison comparison) {
        return new Generated(FeedbackSource.TEMPLATE, summary, List.of(tip),
                new FeedbackDetail(good, focus, comparison, null), null, null);
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    record Source(Exercise exercise, String analyzerVersion, int repCount, List<Reading> readings,
                  Integer painLevel,
                  AnalysisRequest.StartTilt startTilt, List<Integer> depths, Instant startedAt,
                  HistoryComparison.Previous previous, LongSupplier recentCalls) {}

    record Generated(FeedbackSource source, String summary, List<String> tips, FeedbackDetail detail, String model,
                     String promptVersion) {
        private Generated called(String calledModel) {
            return new Generated(source, summary, tips, detail, calledModel, FeedbackGenerator.PROMPT_VERSION);
        }
    }
}
