package com.samgim.common;

import java.util.ArrayList;
import java.util.List;

import jakarta.validation.ConstraintViolationException;
import org.apache.catalina.connector.ClientAbortException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestValueException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ErrorResponse> handleApiException(ApiException exception) {
        return ResponseEntity.status(exception.getStatus())
                .body(new ErrorResponse(exception.getCode(), exception.getMessage(), exception.getFieldErrors()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> handleBodyValidation(MethodArgumentNotValidException exception) {
        return invalidInput(validationErrors(exception.getAllErrors()));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ErrorResponse> handleMethodValidation(HandlerMethodValidationException exception) {
        if (exception.isForReturnValue()) {
            return handleUnexpected(exception);
        }

        List<ErrorResponse.FieldError> errors = new ArrayList<>();
        for (var result : exception.getParameterValidationResults()) {
            if (result instanceof ParameterErrors parameterErrors) {
                errors.addAll(validationErrors(parameterErrors.getAllErrors()));
            } else {
                String name = result.getMethodParameter().getParameterName();
                result.getResolvableErrors().forEach(error ->
                        errors.add(new ErrorResponse.FieldError(name, error.getDefaultMessage())));
            }
        }
        return invalidInput(errors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ErrorResponse> handleConstraintViolations(ConstraintViolationException exception) {
        return invalidInput(exception.getConstraintViolations().stream()
                .map(violation -> {
                    String field = "";
                    for (var node : violation.getPropertyPath()) {
                        field = node.getName();
                    }
                    return new ErrorResponse.FieldError(field, violation.getMessage());
                })
                .toList());
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        HttpMediaTypeNotSupportedException.class,
        TypeMismatchException.class,
        MissingRequestValueException.class
    })
    ResponseEntity<ErrorResponse> handleInvalidInput() {
        return invalidInput(List.of());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorResponse> handleTooLargeUpload() {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new ErrorResponse("FILE_TOO_LARGE", "파일 용량이 제한을 넘었습니다."));
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    ResponseEntity<ErrorResponse> handleMissingPart(MissingServletRequestPartException exception) {
        return invalidInput(List.of(new ErrorResponse.FieldError(exception.getRequestPartName(), "필수 항목입니다.")));
    }

    @ExceptionHandler(MultipartException.class)
    ResponseEntity<ErrorResponse> handleInvalidMultipart() {
        return invalidInput(List.of());
    }

    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    ResponseEntity<ErrorResponse> handleNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("NOT_FOUND", "요청한 대상을 찾을 수 없습니다."));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> handleMethodNotAllowed(HttpRequestMethodNotSupportedException exception) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .headers(exception.getHeaders())
                .body(new ErrorResponse("METHOD_NOT_ALLOWED", "지원하지 않는 요청 메서드입니다."));
    }

    @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
    void handleSecurityException(RuntimeException exception) {
        // Let Spring Security's ExceptionTranslationFilter handle authorization failures from controllers.
        throw exception;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> handleUnexpected(Exception exception) {
        if (isClientDisconnect(exception)) {
            log.debug("클라이언트가 연결을 끊었습니다.", exception);
            return null;
        }
        log.error("Unhandled API exception", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorResponse("INTERNAL_ERROR", "서버 오류가 발생했습니다."));
    }

    /**
     * JSON 변환 예외 등에 감싸여 오므로 원인을 따라간다. 메시지 문구로 판단하면 DB 연결 끊김 같은 서버 오류까지
     * 숨기게 되어, 클라이언트와의 입출력에서만 나는 예외 타입만 본다.
     */
    private static boolean isClientDisconnect(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof AsyncRequestNotUsableException || cause instanceof ClientAbortException) {
                return true;
            }
        }
        return false;
    }

    private static List<ErrorResponse.FieldError> validationErrors(List<ObjectError> errors) {
        return errors.stream()
                .map(error -> {
                    String field = error instanceof FieldError fieldError ? fieldError.getField() : error.getObjectName();
                    return new ErrorResponse.FieldError(field, error.getDefaultMessage());
                })
                .toList();
    }

    private static ResponseEntity<ErrorResponse> invalidInput(List<ErrorResponse.FieldError> errors) {
        return ResponseEntity.badRequest()
                .body(new ErrorResponse("INVALID_INPUT", "입력값을 확인해 주세요.", errors));
    }
}
