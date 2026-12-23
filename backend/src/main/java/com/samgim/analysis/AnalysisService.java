package com.samgim.analysis;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.Exercise;
import com.samgim.common.NotFound;
import com.samgim.common.Role;
import com.samgim.common.TimeIdCursor;
import com.samgim.user.UserLocks;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static java.util.stream.Collectors.groupingBy;

@Service
class AnalysisService {
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private final AnalysisRepository analyses;
    private final AnalysisMeasurementRepository measurements;
    private final ImbalanceEvaluator evaluator;
    private final FeedbackService feedback;
    private final Notices notices;
    private final TransactionTemplate transaction;
    private final List<AnalysisShareChecker> shares;
    private final UserLocks users;

    AnalysisService(AnalysisRepository analyses, AnalysisMeasurementRepository measurements,
                    ImbalanceEvaluator evaluator, FeedbackService feedback, Notices notices,
                    TransactionTemplate transaction,
                    List<AnalysisShareChecker> shares, UserLocks users) {
        this.users = users;
        this.analyses = analyses;
        this.measurements = measurements;
        this.evaluator = evaluator;
        this.feedback = feedback;
        this.notices = notices;
        this.transaction = transaction;
        this.shares = shares;
    }

    // DB 연결을 잡은 채 LLM을 기다리지 않도록 저장만 트랜잭션으로 묶는다.
    AnalysisResponse create(long userId, AnalysisRequest request) {
        var startedAt = Instant.now();
        var ordered = AnalysisInput.normalize(request);
        var startTilt = AnalysisInput.startTilt(request);
        var evaluated = ordered.stream().map(measurement -> new Evaluated(measurement, evaluator.evaluate(measurement)))
                .toList();
        int repCount = ordered.getFirst().reps().size();
        Level overall = evaluated.stream().map(value -> value.result().level()).max(Comparator.naturalOrder())
                .orElseThrow();

        var generated = feedback.generate(new FeedbackService.Source(request.exercise(), request.analyzerVersion(),
                repCount, evaluated.stream().map(Evaluated::reading).toList(),
                request.pain() == null ? null : request.pain().level(), startTilt, request.depths(), startedAt,
                previous(userId, request.exercise()),
                () -> analyses.countByUserIdAndFeedbackModelNotNullAndCreatedAtAfter(userId,
                        Instant.now().minus(1, ChronoUnit.DAYS))));

        return transaction.execute(status -> {
            // LLM을 기다리는 사이에 탈퇴했을 수 있다.
            users.requireExisting(userId);
            Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
            var analysis = analyses.save(new Analysis(userId, request, startTilt, repCount, overall, generated,
                    createdAt));
            measurements.saveAll(evaluated.stream()
                    .map(value -> new AnalysisMeasurement(analysis.id(), value.measurement(), value.result())).toList());
            return analysis.detail(evaluated.stream().map(Evaluated::response).toList(), notices, true);
        });
    }

    private HistoryComparison.Previous previous(long userId, Exercise exercise) {
        return analyses.findFirstByUserIdAndExerciseOrderByCreatedAtDescIdDesc(userId, exercise)
                .map(analysis -> new HistoryComparison.Previous(analysis.id(), analysis.analyzerVersion(),
                        analysis.createdAt(), measurements.findByAnalysisId(analysis.id()).stream()
                        .map(AnalysisMeasurement::reading).toList()))
                .orElse(null);
    }

    @Transactional(readOnly = true)
    CursorPage<AnalysisResponse.Item> list(long userId, String exercise, String from, String to, Integer size,
                                           String cursor) {
        int limit = Cursors.resolveSize(size);
        var filters = AnalysisQuery.parse(exercise, from, to, cursor);
        var selected = analyses.findBy(filters.forUser(userId), query -> query.sortBy(NEWEST_FIRST).limit(limit + 1).all());
        if (selected.isEmpty()) {
            return new CursorPage<>(List.of(), null);
        }

        boolean hasMore = selected.size() > limit;
        var page = hasMore ? selected.subList(0, limit) : selected;
        var issueRows = measurements.findIssues(page.stream().map(Analysis::id).toList()).stream()
                .collect(groupingBy(AnalysisMeasurementRepository.IssueRow::getAnalysisId));
        var items = page.stream().map(analysis -> {
            var keys = ExerciseProtocol.forExercise(analysis.exercise()).keys();
            var issues = issueRows.getOrDefault(analysis.id(), List.of()).stream()
                    .sorted(Comparator.comparingInt(row -> keys.indexOf(new ExerciseProtocol.Key(row.getMetric(), row.getPhase()))))
                    .map(row -> new AnalysisResponse.Issue(row.getMetric(), row.getPhase(), row.getLevel(),
                            AnalysisResponse.directionOf(row.getMedianValue(), row.getLevel())))
                    .toList();
            return analysis.item(issues);
        }).toList();
        var last = page.getLast();
        String next = hasMore ? new TimeIdCursor(last.createdAt(), last.id()).encode() : null;
        return new CursorPage<>(items, next);
    }

    @Transactional(readOnly = true)
    AnalysisResponse detail(long userId, Role role, long analysisId) {
        if (role == Role.TRAINER && shares.stream().noneMatch(share -> share.isSharedWith(analysisId, userId))) {
            throw NotFound.create();
        }
        var found = role == Role.TRAINER
                ? analyses.findById(analysisId) : analyses.findByIdAndUserId(analysisId, userId);
        var analysis = found.orElseThrow(NotFound::create);
        var keys = ExerciseProtocol.forExercise(analysis.exercise()).keys();
        var ordered = measurements.findByAnalysisId(analysisId).stream()
                .sorted(Comparator.comparingInt(measurement -> keys.indexOf(measurement.key())))
                .map(AnalysisMeasurement::response)
                .toList();
        // 트레이너에게는 첨부하지 않은 지난 기록이 드러나지 않게 한다.
        return analysis.detail(ordered, notices, role != Role.TRAINER);
    }

    private record Evaluated(AnalysisRequest.Measurement measurement, ImbalanceEvaluator.Result result) {
        Reading reading() {
            return new Reading(measurement.metric(), measurement.phase(), result.median(), result.level(),
                    result.affectedReps(), measurement.reps().stream().map(AnalysisRequest.Rep::value).toList());
        }

        AnalysisResponse.Measurement response() {
            return AnalysisResponse.Measurement.from(measurement.metric(), measurement.phase(), result.median(),
                    result.level(), result.affectedReps(), result.timeMs());
        }
    }
}
