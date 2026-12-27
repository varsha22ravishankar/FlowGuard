package com.flowguard.backend.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.config.CorrelationIdFilter;
import java.time.Instant;
import org.slf4j.MDC;

/**
 * Standard envelope returned by all successful FlowGuard REST endpoints.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
        boolean success,
        T data,
        Instant timestamp,
        String correlationId) {

    public static <T> ApiResponse<T> ok(T data, Instant timestamp) {
        return new ApiResponse<>(true, data, timestamp, MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY));
    }

    public static <T> ApiResponse<T> ok(T data, Instant timestamp, String correlationId) {
        return new ApiResponse<>(true, data, timestamp, correlationId);
    }
}
