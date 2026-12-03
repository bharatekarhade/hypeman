package com.hypeman.common;

import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns every exception a controller throws into an {@link ApiError}. */
@RestControllerAdvice
class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApplicationException.class)
    ResponseEntity<ApiError> handle(ApplicationException e) {
        return ResponseEntity.status(statusFor(e.code())).body(ApiError.of(e.code(), e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> handle(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + " " + error.getDefaultMessage())
                .sorted()
                .collect(Collectors.joining("; "));
        return validationFailed(message);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> handle(HttpMessageNotReadableException e) {
        return validationFailed("The request body is missing or isn't valid JSON.");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> handle(Exception e) {
        // Spring's own errors, such as an unknown path or the wrong method, keep their status.
        if (e instanceof ErrorResponse spring) {
            HttpStatusCode status = spring.getStatusCode();
            HttpStatus known = HttpStatus.resolve(status.value());
            String code = known != null ? known.name() : "HTTP_" + status.value();
            String message = spring.getBody().getDetail() != null ? spring.getBody().getDetail() : code;
            return ResponseEntity.status(status).body(ApiError.of(code, message));
        }
        log.error("Unhandled exception", e);
        return ResponseEntity.internalServerError()
                .body(ApiError.of("INTERNAL_ERROR", "Something went wrong on our side."));
    }

    private static ResponseEntity<ApiError> validationFailed(String message) {
        return ResponseEntity.unprocessableContent().body(ApiError.of("VALIDATION_FAILED", message));
    }

    /** Maps application error codes to HTTP only at the web boundary. */
    private static HttpStatus statusFor(String code) {
        return switch (code) {
            case "UNAUTHORIZED", "INVALID_IDENTITY_TOKEN", "INVALID_REFRESH_TOKEN", "REFRESH_TOKEN_REUSED", "ACCOUNT_DELETED" ->
                    HttpStatus.UNAUTHORIZED;
            case "PACK_NOT_PURCHASED" -> HttpStatus.PAYMENT_REQUIRED;
            case "PACK_NOT_OWNED", "PURCHASE_ACCOUNT_MISMATCH", "ACCOUNT_BANNED", "SUBMIT_BANNED" -> HttpStatus.FORBIDDEN;
            case "LIMIT_REACHED" -> HttpStatus.TOO_MANY_REQUESTS;
            case "PACK_NOT_FOUND", "CLIP_NOT_FOUND", "USER_NOT_FOUND" -> HttpStatus.NOT_FOUND;
            case "PACK_NOT_EDITABLE", "PACK_CLIPS_NOT_READY", "PACK_NOT_LIVE", "UPLOAD_NOT_FOUND", "PACK_NOT_IN_REVIEW", "PACK_CHANGED",
                    "ALREADY_TAKEN_DOWN" -> HttpStatus.CONFLICT;
            case "VALIDATION_FAILED", "UPLOAD_TOO_LARGE", "UNSUPPORTED_FILE_TYPE", "APPLE_REAUTH_REQUIRED",
                    "INVALID_APPLE_AUTHORIZATION_CODE", "APPLE_ACCOUNT_MISMATCH", "INVALID_TRANSACTION", "UNKNOWN_PRODUCT",
                    "TOO_MANY_GOALS", "NAME_REQUIRED" ->
                    HttpStatus.UNPROCESSABLE_CONTENT;
            case "APPLE_REVOKE_FAILED" -> HttpStatus.BAD_GATEWAY;
            case "MEDIA_UNAVAILABLE", "APPLE_REVOKE_UNAVAILABLE" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }
}
