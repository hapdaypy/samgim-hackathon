package com.samgim.common;

import java.util.List;

public record ErrorResponse(String code, String message, List<FieldError> fieldErrors) {
    public ErrorResponse(String code, String message) {
        this(code, message, List.of());
    }

    public record FieldError(String field, String message) {}
}
