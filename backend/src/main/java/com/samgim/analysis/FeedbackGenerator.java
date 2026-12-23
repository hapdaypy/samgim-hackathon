package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.List;

import com.samgim.common.Exercise;

public interface FeedbackGenerator {
    String INSTRUCTIONS = """
            받은 측정값만 설명하세요. 없는 수치를 만들지 마세요.
            근력 차이, 골격 이상, 질환을 원인으로 단정하지 마세요.
            쉬운 한국어 존댓말로 쓰고, summary와 tips만 포함하는 JSON 객체를 반환하세요.
            summary는 200자 이하인 한 문장, tips는 각각 200자 이하인 문자열 1~3개의 배열입니다.
            """;

    Output generate(Input input) throws Exception;

    record Input(Exercise exercise, int repCount, List<Issue> issues) {}

    record Issue(Metric metric, Phase phase, BigDecimal value, Unit unit, Direction direction,
                 int affectedReps, Level level) {}

    record Output(String summary, List<String> tips) {}
}
