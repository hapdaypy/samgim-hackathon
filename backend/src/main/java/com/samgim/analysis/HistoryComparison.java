package com.samgim.analysis;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.samgim.common.Exercise;
import org.springframework.stereotype.Component;

@Component
class HistoryComparison {
    private final FeedbackRules rules;
    private final FeedbackProperties properties;

    HistoryComparison(FeedbackRules rules, FeedbackProperties properties) {
        this.rules = rules;
        this.properties = properties;
    }

    /** previous는 같은 회원·종목의 바로 앞 기록 하나다. 비교할 수 없거나 말할 변화가 없으면 null. */
    AnalysisResponse.Comparison compare(Exercise exercise, String analyzerVersion, Instant startedAt,
                                        List<Reading> current, Previous previous) {
        if (previous == null || !previous.analyzerVersion().equals(analyzerVersion)
                || previous.createdAt().isBefore(startedAt.minus(properties.compareMaxAge()))) {
            return null;
        }
        List<Change> changes = new ArrayList<>();
        for (Reading now : current) {
            previous.readings().stream().filter(before -> before.key().equals(now.key())).findFirst()
                    .map(before -> change(before, now)).ifPresent(changes::add);
        }
        if (changes.isEmpty()) {
            return null;
        }
        var priority = rules.priority(current);
        var selected = changes.stream()
                .filter(change -> !priority.isEmpty() && change.reading().equals(priority.getFirst()))
                .findFirst()
                // max는 같은 값 가운데 뒤의 것을 고르므로, 앞의 것이 남도록 직접 줄인다.
                .orElseGet(() -> changes.stream().reduce((best, next) -> rules.compareRatios(
                        next.difference(), next.reading().metric().unit(),
                        best.difference(), best.reading().metric().unit()) > 0 ? next : best).orElseThrow());
        return new AnalysisResponse.Comparison(previous.id(), previous.createdAt(),
                FeedbackText.comparison(exercise, selected.reading(), selected.kind()));
    }

    private Change change(Reading before, Reading now) {
        if (before.level() == Level.BALANCED && now.level() == Level.BALANCED
                || rules.unsteady(before) || rules.unsteady(now)) {
            return null;
        }
        BigDecimal difference = now.median().subtract(before.median()).abs();
        if (before.level() != Level.BALANCED && now.level() != Level.BALANCED
                && before.direction() != now.direction()) {
            return new Change(now, Kind.SIDE_CHANGED, difference);
        }
        BigDecimal growth = now.median().abs().subtract(before.median().abs());
        BigDecimal limit = properties.change(now.metric().unit());
        if (growth.compareTo(limit) >= 0) {
            return new Change(now, Kind.WORSENED, difference);
        }
        return growth.compareTo(limit.negate()) <= 0 ? new Change(now, Kind.IMPROVED, difference) : null;
    }

    enum Kind { IMPROVED, WORSENED, SIDE_CHANGED }

    record Previous(long id, String analyzerVersion, Instant createdAt, List<Reading> readings) {}

    private record Change(Reading reading, Kind kind, BigDecimal difference) {}
}
