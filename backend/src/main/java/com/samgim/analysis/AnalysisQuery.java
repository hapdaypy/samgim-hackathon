package com.samgim.analysis;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.samgim.common.Exercise;
import com.samgim.common.TimeIdCursor;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import static com.samgim.analysis.AnalysisInput.invalid;

record AnalysisQuery(Exercise exercise, Instant from, Instant until, TimeIdCursor position) {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    static AnalysisQuery parse(String exercise, String from, String to, String cursor) {
        if ((from == null) != (to == null)) {
            throw invalid(from == null ? "from" : "to", "조회 시작일과 종료일을 함께 입력해 주세요.");
        }
        Instant start = null;
        Instant end = null;
        if (from != null) {
            LocalDate first = parseDate("from", from);
            LocalDate last = parseDate("to", to);
            if (first.isAfter(last)) {
                throw invalid("to", "조회 종료일은 시작일보다 빠를 수 없습니다.");
            }
            if (ChronoUnit.DAYS.between(first, last) >= 92) {
                throw invalid("to", "조회 기간은 양끝 날짜를 포함해 최대 92일입니다.");
            }
            start = first.atStartOfDay(SEOUL).toInstant();
            end = last.plusDays(1).atStartOfDay(SEOUL).toInstant();
        }
        var parsedExercise = parseExercise(exercise);
        var position = cursor == null ? null : TimeIdCursor.decode(cursor);
        return new AnalysisQuery(parsedExercise, start, end, position);
    }

    Specification<Analysis> forUser(long userId) {
        return (root, query, builder) -> {
            List<Predicate> conditions = new ArrayList<>();
            conditions.add(builder.equal(root.get("userId"), userId));
            if (exercise != null) {
                conditions.add(builder.equal(root.get("exercise"), exercise));
            }
            if (from != null) {
                conditions.add(builder.greaterThanOrEqualTo(root.get("createdAt"), from));
                conditions.add(builder.lessThan(root.get("createdAt"), until));
            }
            if (position != null) {
                conditions.add(builder.or(
                        builder.lessThan(root.get("createdAt"), position.time()),
                        builder.and(builder.equal(root.get("createdAt"), position.time()),
                                builder.lessThan(root.get("id"), position.id()))));
            }
            return builder.and(conditions.toArray(Predicate[]::new));
        };
    }

    private static Exercise parseExercise(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Exercise.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw invalid("exercise", "종목을 확인해 주세요.");
        }
    }

    private static LocalDate parseDate(String field, String date) {
        try {
            if (date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                return LocalDate.parse(date);
            }
        } catch (DateTimeException exception) {
            throw invalid(field, "날짜는 YYYY-MM-DD 형식의 유효한 날짜여야 합니다.");
        }
        throw invalid(field, "날짜는 YYYY-MM-DD 형식의 유효한 날짜여야 합니다.");
    }
}
