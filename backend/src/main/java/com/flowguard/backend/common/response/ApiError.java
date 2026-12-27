package com.flowguard.backend.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * Standard structured error payload returned by {@link com.flowguard.backend.common.exception.GlobalExceptionHandler}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(
        boolean success,
        String errorCode,
        String message,
        int status,
        String path,
        Instant timestamp,
        String correlationId,
        List<FieldErrorDetail> fieldErrors) {

    public record FieldErrorDetail(String field, String message) {
    }

    public static ApiError of(
            String errorCode,
            String message,
            int status,
            String path,
            Instant timestamp,
            String correlationId) {
        return new ApiError(false, errorCode, message, status, path, timestamp, correlationId, null);
    }

    public static ApiError withFieldErrors(
            String errorCode,
            String message,
            int status,
            String path,
            Instant timestamp,
            String correlationId,
            List<FieldErrorDetail> fieldErrors) {
        return new ApiError(false, errorCode, message, status, path, timestamp, correlationId, fieldErrors);
    }
}
