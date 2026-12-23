package com.samgim.analysis;

import java.util.List;

import com.samgim.common.Exercise;

public interface FeedbackGenerator {
    /** 지시문을 고치면 올린다. */
    String PROMPT_VERSION = "1";

    String INSTRUCTIONS = """
            당신은 헬스 초보자에게 좌우 균형 측정 결과를 설명하는 코치입니다.
            입력은 운동 영상에서 잰 좌우 차이입니다. 이 자료에 있는 것만 말하세요.
            무엇이 어느 쪽으로 치우쳤는지는 화면이 fact 문장으로 먼저 보여줍니다. 되풀이하지 말고 이어지는 설명을 쓰세요.

            - good: steady의 fact를 바탕으로 한 칭찬이나 depthConsistency가 STEADY인 것 에 대한 칭찬 한 문장. 둘 다 없으면 null. 시작 자세와 비슷했다는 것을 좌우가 똑같다는 말로 바꾸지 마세요.
            - repCount가 1이면 "매번", "모든 반복"처럼 여러 번 했다는 말을 쓰지 마세요.
            - focusText: focus 항목을 먼저 보면 좋은 이유 한두 문장. 동작을 시키는 말은 tips에만 쓰세요. trend가 INCREASING이면 처음 두 번보다 마지막 두 번에서 더 치우쳤다고 알려 주세요. 계속 커졌다고 하지는 마세요.
            - tips: 다음 세트에서 해볼 동작 1~2개. 한 항목에 동작 하나씩. 무게를 늘리거나 더 깊이 내려가라고 하지 마세요. depthConsistency가 VARIED면 깊이를 일정하게 하는 것도 좋습니다.
            - accessoryCode: accessoryCandidates 중 focus에 가장 맞는 것 하나. 맞는 것이 없으면 null.

            왼쪽, 오른쪽이라는 말과 각도, 비율 같은 측정 수치는 쓰지 마세요.
            치우친 원인은 이 자료로 알 수 없습니다. 근력 차이, 뼈나 관절의 이상, 질환을 원인으로 말하지 마세요.
            허리 굽음, 상체 숙임, 무게가 적당한지, 깊이가 충분한지는 재지 않았으니 평가하지 마세요.
            쉬운 한국어 존댓말로, 겁주지 않고 짧게 쓰세요.
            """;

    /** 호출에 쓰는 모델. null이면 generate를 부르지 않는다. */
    String model();

    Reply generate(Input input) throws Exception;

    record Input(Exercise exercise, int repCount, List<Issue> issues, List<Steady> steady, Focus focus,
                 DepthConsistency depthConsistency, List<Candidate> accessoryCandidates) {}

    record Issue(Metric metric, String name, String phase, Level level, String fact, int affectedReps, Trend trend) {}

    record Steady(String name, String phase, String fact) {}

    record Focus(String name, String phase) {}

    record Candidate(String code, String name) {}

    record Output(String good, String focusText, List<String> tips, String accessoryCode) {}

    record Reply(Output output, long inputTokens, long outputTokens) {}

    enum Trend { INCREASING, DECREASING, STEADY }

    enum DepthConsistency { STEADY, VARIED }
}
