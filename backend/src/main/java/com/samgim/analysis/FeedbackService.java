package com.samgim.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class FeedbackService {
    private static final Logger log = LoggerFactory.getLogger(FeedbackService.class);
    private static final String CHECK_FORM = "거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요.";

    private final FeedbackGenerator generator;
    private final AnalysisProperties properties;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    FeedbackService(FeedbackGenerator generator, AnalysisProperties properties) {
        this.generator = generator;
        this.properties = properties;
    }

    AnalysisResponse.Feedback generate(FeedbackGenerator.Input input) {
        if (input.issues().isEmpty()) {
            return template("일정한 불균형은 보이지 않았어요.", "같은 속도로 움직이며 좌우 균형을 확인해 보세요.");
        }

        var pending = executor.submit(() -> generator.generate(input));
        try {
            var output = pending.get(properties.feedbackTimeout().toNanos(), TimeUnit.NANOSECONDS);
            if (valid(output)) {
                return new AnalysisResponse.Feedback(FeedbackSource.LLM, output.summary(), List.copyOf(output.tips()));
            }
            log.warn("분석 피드백 응답 형식이 올바르지 않습니다.");
        } catch (TimeoutException exception) {
            pending.cancel(true);
            log.warn("분석 피드백 호출 시간이 초과되었습니다.");
        } catch (ExecutionException exception) {
            log.warn("분석 피드백 생성에 실패했습니다.");
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            log.warn("분석 피드백 대기가 중단되었습니다.");
        }
        return template(issueSummary(input.issues()), CHECK_FORM);
    }

    private static boolean valid(FeedbackGenerator.Output output) {
        return output != null && validText(output.summary()) && output.tips() != null
                && output.tips().size() >= 1 && output.tips().size() <= 3
                && output.tips().stream().allMatch(FeedbackService::validText);
    }

    private static boolean validText(String text) {
        return text != null && !text.isBlank() && text.codePointCount(0, text.length()) <= 200;
    }

    private static AnalysisResponse.Feedback template(String summary, String tip) {
        return new AnalysisResponse.Feedback(FeedbackSource.TEMPLATE, summary, List.of(tip));
    }

    private static String issueSummary(List<FeedbackGenerator.Issue> issues) {
        Map<Group, List<Metric>> groups = new LinkedHashMap<>();
        for (var issue : issues) {
            var group = new Group(issue.direction(), issue.level());
            groups.computeIfAbsent(group, key -> new ArrayList<>()).add(issue.metric());
        }
        return String.join(" ", groups.entrySet().stream().map(entry -> {
            var group = entry.getKey();
            var labels = entry.getValue().stream().distinct().map(Metric::label).toList();
            String direction = group.direction() == Direction.RIGHT ? "오른쪽" : "왼쪽";
            String degree = group.level() == Level.SLIGHT ? "약간" : "뚜렷한";
            return joinLabels(labels) + "에서 " + direction + "으로 " + degree + " 치우침이 보였어요.";
        }).toList());
    }

    private static String joinLabels(List<String> labels) {
        if (labels.size() == 1) {
            return labels.getFirst();
        }
        String preceding = labels.get(labels.size() - 2);
        char last = preceding.charAt(preceding.length() - 1);
        String particle = (last - '가') % 28 == 0 ? "와 " : "과 ";
        return String.join(", ", labels.subList(0, labels.size() - 1)) + particle + labels.getLast();
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    private record Group(Direction direction, Level level) {}
}
