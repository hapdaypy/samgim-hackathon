package com.samgim.call;

import com.samgim.common.ApiException;
import org.springframework.http.HttpStatus;

final class CallErrors {
    private CallErrors() {}

    static ApiException invalidState() {
        return conflict("INVALID_STATE", "지금 상태에서는 할 수 없습니다.");
    }

    static ApiException requestAlreadyOpen() {
        return conflict("REQUEST_ALREADY_OPEN", "진행 중인 요청이 있습니다.");
    }

    static ApiException callAlreadyActive() {
        return conflict("CALL_ALREADY_ACTIVE", "이미 통화 중입니다.");
    }

    static ApiException trainerBusy() {
        return conflict("TRAINER_BUSY", "트레이너가 지금 통화할 수 없습니다.");
    }

    static ApiException callEnded() {
        return conflict("CALL_ENDED", "끝난 통화입니다.");
    }

    static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다.");
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
