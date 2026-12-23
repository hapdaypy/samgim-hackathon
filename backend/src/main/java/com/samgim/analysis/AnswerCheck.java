package com.samgim.analysis;

import java.util.List;
import java.util.regex.Pattern;

/** 구조화 출력의 스키마로 막을 수 없는 것을 검사한다. */
final class AnswerCheck {
    private static final Pattern MEASUREMENT = Pattern.compile("\\d\\s*(°|도|%|％|퍼센트|cm|kg)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern SIDE = Pattern.compile("왼|오른\\s*(쪽|발|손|팔|다리|무릎|어깨|골반)",
            Pattern.UNICODE_CHARACTER_CLASS);

    private AnswerCheck() {}

    static boolean accepts(FeedbackGenerator.Output output, FeedbackGenerator.Input input, List<String> bannedWords) {
        if (output == null || output.tips() == null || output.tips().isEmpty() || output.tips().size() > 2) {
            return false;
        }
        boolean praiseAllowed = !input.steady().isEmpty()
                || input.depthConsistency() == FeedbackGenerator.DepthConsistency.STEADY;
        if (output.good() != null && (!praiseAllowed || !acceptsText(output.good(), bannedWords))) {
            return false;
        }
        if (output.accessoryCode() != null && input.accessoryCandidates().stream()
                .noneMatch(candidate -> candidate.code().equals(output.accessoryCode()))) {
            return false;
        }
        return acceptsText(output.focusText(), bannedWords)
                && output.tips().stream().allMatch(tip -> acceptsText(tip, bannedWords));
    }

    private static boolean acceptsText(String text, List<String> bannedWords) {
        return text != null && !text.isBlank() && text.codePointCount(0, text.length()) <= 200
                && !MEASUREMENT.matcher(text).find() && !SIDE.matcher(text).find()
                && bannedWords.stream().noneMatch(text::contains);
    }
}
