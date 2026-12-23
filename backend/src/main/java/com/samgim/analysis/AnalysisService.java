package com.samgim.analysis;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.NotFound;
import com.samgim.common.Role;
import com.samgim.common.TimeIdCursor;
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
    private final TransactionTemplate transaction;
    private final List<AnalysisShareChecker> shares;

    AnalysisService(AnalysisRepository analyses, AnalysisMeasurementRepository measurements,
                    ImbalanceEvaluator evaluator, FeedbackService feedback, TransactionTemplate transaction,
                    List<AnalysisShareChecker> shares) {
        this.analyses = analyses;
        this.measurements = measurements;
        this.evaluator = evaluator;
        this.feedback = feedback;
        this.transaction = transaction;
        this.shares = shares;
    }

    AnalysisResponse create(long userId, AnalysisRequest request) {
        var ordered = AnalysisInput.normalize(request);
        var evaluated = ordered.stream().map(measurement -> new Evaluated(measurement, evaluator.evaluate(measurement)))
                .toList();
        int repCount = ordered.getFirst().reps().size();
        Level overall = evaluated.stream().map(value -> value.result().level()).max(Comparator.naturalOrder())
                .orElseThrow();

        var responses = evaluated.stream().map(Evaluated::response).toList();
        var issues = responses.stream().filter(result -> result.level() != Level.BALANCED)
                .map(AnalysisResponse.Measurement::feedbackIssue).toList();
        var generated = feedback.generate(new FeedbackGenerator.Input(request.exercise(), repCount, issues));

        return transaction.execute(status -> {
            Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
            var analysis = analyses.save(new Analysis(userId, request, repCount, overall, generated, createdAt));
            measurements.saveAll(evaluated.stream()
                    .map(value -> new AnalysisMeasurement(analysis.id(), value.measurement(), value.result())).toList());
            return analysis.detail(responses);
        });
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
        return analysis.detail(ordered);
    }

    private record Evaluated(AnalysisRequest.Measurement measurement, ImbalanceEvaluator.Result result) {
        AnalysisResponse.Measurement response() {
            return AnalysisResponse.Measurement.from(measurement.metric(), measurement.phase(), result.median(),
                    result.level(), result.affectedReps(), result.timeMs());
        }
    }
}
