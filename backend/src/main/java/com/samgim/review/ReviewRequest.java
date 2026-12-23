package com.samgim.review;

import com.samgim.common.InvalidInput;
import com.samgim.common.StrictInteger;
import com.samgim.common.StrictString;
import com.samgim.common.Texts;
import tools.jackson.databind.annotation.JsonDeserialize;

public record ReviewRequest(
        @JsonDeserialize(using = StrictInteger.class) Integer rating,
        @JsonDeserialize(using = StrictString.class) String text) {
    private static final int MAX_TEXT_LENGTH = 500;

    /** 검사에 통과하면 앞뒤 공백을 빼고, 빈 글은 null로 바꾼 요청을 돌려준다. */
    public ReviewRequest validated() {
        if (rating == null || rating < 1 || rating > 5) {
            throw InvalidInput.field("rating", "별점은 1~5점으로 선택해 주세요.");
        }
        String stripped = text == null ? "" : text.strip();
        if (Texts.length(stripped) > MAX_TEXT_LENGTH || Texts.hasNul(stripped)) {
            throw InvalidInput.field("text", "리뷰는 500자 이하로 입력해 주세요.");
        }
        return new ReviewRequest(rating, stripped.isEmpty() ? null : stripped);
    }
}
