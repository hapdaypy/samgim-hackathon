package com.samgim.analysis;

import java.util.List;

import com.samgim.common.Exercise;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.samgim.analysis.FeedbackFixtures.BANNED;
import static com.samgim.analysis.FeedbackGenerator.DepthConsistency;
import static org.assertj.core.api.Assertions.assertThat;

class AnswerCheckTest {
    @Test
    void acceptsAnAnswerWithinTheLimits() {
        String longest = "가".repeat(199) + "😀";
        assertThat(accepts("칭찬", longest, List.of("하나", "둘"), "SIDE_PLANK")).isTrue();
        assertThat(accepts(null, "설명", List.of("하나"), null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\n"})
    void rejectsBlankSentences(String blank) {
        assertRejectedEverywhere(blank);
    }

    @Test
    void rejectsMoreThan200CodePointsAndWrongTipCounts() {
        assertRejectedEverywhere("가".repeat(200) + "😀");
        assertThat(accepts(null, "설명", List.of(), null)).isFalse();
        assertThat(accepts(null, "설명", List.of("1", "2", "3"), null)).isFalse();
        assertThat(accepts(null, null, List.of("팁"), null)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"10° 기울었어요", "5 도 차이", "20% 정도", "3퍼센트", "2cm 내려요", "10 kg", "5KG", "１０도"})
    void rejectsMeasurements(String text) {
        assertRejectedEverywhere(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"왼쪽을 보세요", "왼발에 힘", "오른쪽", "오른 무릎", "오른발", "오른손", "오른팔", "오른다리", "오른 어깨",
        "오른  골반"})
    void rejectsSides(String text) {
        assertRejectedEverywhere(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"3번 해 보세요", "2세트", "올바른 자세", "계단을 오른다", "천천히 내려가요"})
    void acceptsOrdinaryWords(String text) {
        assertThat(accepts(text, text, List.of(text), null)).isTrue();
    }

    @Test
    void rejectsEveryBannedWordEvenInTheSecondTip() {
        for (String word : BANNED) {
            assertThat(accepts(null, "설명", List.of("첫 문장", "이건 " + word + " 이야기"), null)).as(word).isFalse();
        }
    }

    @Test
    void rejectsPraiseWithoutGrounds() {
        var steady = List.of(new FeedbackGenerator.Steady("어깨 기울기", "가장 내려갔을 때", "사실"));
        var praise = new FeedbackGenerator.Output("칭찬", "설명", List.of("팁"), null);
        assertThat(AnswerCheck.accepts(praise, input(List.of(), null), BANNED)).isFalse();
        assertThat(AnswerCheck.accepts(praise, input(List.of(), DepthConsistency.VARIED), BANNED)).isFalse();
        assertThat(AnswerCheck.accepts(praise, input(List.of(), DepthConsistency.STEADY), BANNED)).isTrue();
        assertThat(AnswerCheck.accepts(praise, input(steady, DepthConsistency.VARIED), BANNED)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"STEP_UP", "UNKNOWN", ""})
    void rejectsAnAccessoryThatWasNotSent(String code) {
        assertThat(accepts(null, "설명", List.of("팁"), code)).isFalse();
    }

    private static void assertRejectedEverywhere(String text) {
        assertThat(accepts(text, "설명", List.of("팁"), null)).isFalse();
        assertThat(accepts(null, text, List.of("팁"), null)).isFalse();
        assertThat(accepts(null, "설명", List.of(text), null)).isFalse();
        assertThat(accepts(null, "설명", List.of("팁", text), null)).isFalse();
    }

    private static boolean accepts(String good, String focusText, List<String> tips, String code) {
        var steady = List.of(new FeedbackGenerator.Steady("어깨 기울기", "가장 내려갔을 때", "사실"));
        return AnswerCheck.accepts(new FeedbackGenerator.Output(good, focusText, tips, code), input(steady, null),
                BANNED);
    }

    private static FeedbackGenerator.Input input(List<FeedbackGenerator.Steady> steady, DepthConsistency depth) {
        return new FeedbackGenerator.Input(Exercise.SQUAT, 3, List.of(), steady, null, depth,
                List.of(new FeedbackGenerator.Candidate("SIDE_PLANK", "사이드 플랭크")));
    }
}
