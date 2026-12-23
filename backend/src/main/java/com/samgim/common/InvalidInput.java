package com.samgim.common;

import java.util.List;

import org.springframework.http.HttpStatus;

public final class InvalidInput {
    private InvalidInput() {}

    public static ApiException field(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "입력값을 확인해 주세요.",
                List.of(new ErrorResponse.FieldError(field, message)));
    }
}
