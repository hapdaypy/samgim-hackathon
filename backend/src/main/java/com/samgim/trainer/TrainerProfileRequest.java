package com.samgim.trainer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.samgim.common.ApiException;
import com.samgim.common.ErrorResponse.FieldError;
import com.samgim.common.Exercise;
import com.samgim.common.StrictInteger;
import com.samgim.common.StrictString;
import com.samgim.common.Texts;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.annotation.JsonDeserialize;

record TrainerProfileRequest(
        @JsonDeserialize(using = StrictString.class) String bio,
        @JsonDeserialize(using = StrictString.class) String certification,
        List<Exercise> specialties,
        @JsonDeserialize(using = StrictInteger.class) Integer callPrice,
        @JsonDeserialize(using = StrictInteger.class) Integer feedbackPrice,
        @JsonDeserialize(using = StrictInteger.class) Integer feedbackAnswerLimit) {
    private static final int MIN_PRICE = 1_000;
    private static final int MAX_PRICE = 1_000_000;

    /** 검사에 통과하면 저장할 값으로 다듬은 요청을 돌려준다. */
    TrainerProfileRequest validated() {
        List<FieldError> errors = new ArrayList<>();
        String strippedBio = bio == null ? "" : bio.strip();
        if (strippedBio.isEmpty() || Texts.length(strippedBio) > 500 || Texts.hasNul(strippedBio)) {
            errors.add(new FieldError("bio", "소개는 1~500자로 입력해 주세요."));
        }
        String strippedCertification = certification == null ? "" : certification.strip();
        if (Texts.length(strippedCertification) > 60 || Texts.hasNul(strippedCertification)) {
            errors.add(new FieldError("certification", "자격은 60자 이하로 입력해 주세요."));
        }
        if (specialties == null || specialties.isEmpty() || specialties.stream().anyMatch(value -> value == null)
                || new HashSet<>(specialties).size() != specialties.size()) {
            errors.add(new FieldError("specialties", "전문 종목을 1개 이상, 중복 없이 선택해 주세요."));
        }
        validatePrice("callPrice", callPrice, errors);
        validatePrice("feedbackPrice", feedbackPrice, errors);
        if (feedbackAnswerLimit == null || feedbackAnswerLimit < 1 || feedbackAnswerLimit > 20) {
            errors.add(new FieldError("feedbackAnswerLimit", "답변 횟수는 1~20회여야 합니다."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "입력값을 확인해 주세요.", errors);
        }
        return new TrainerProfileRequest(strippedBio,
                strippedCertification.isEmpty() ? null : strippedCertification,
                specialties, callPrice, feedbackPrice, feedbackAnswerLimit);
    }

    private static void validatePrice(String field, Integer price, List<FieldError> errors) {
        if (price != null && price != 0 && (price < MIN_PRICE || price > MAX_PRICE)) {
            errors.add(new FieldError(field, "가격은 0원(무료) 또는 1,000원 이상 1,000,000원 이하여야 합니다."));
        }
    }
}
