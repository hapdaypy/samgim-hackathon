package com.samgim.common;

import org.springframework.http.HttpStatus;

public final class NotFound {
    private NotFound() {}

    public static ApiException create() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 대상을 찾을 수 없습니다.");
    }
}
