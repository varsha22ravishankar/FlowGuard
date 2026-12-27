package com.flowguard.backend.modules.idempotency.service;

/**
 * Outcome of executing an operation under idempotency protection.
 */
public record IdempotencyExecutionResult<T>(
        T body,
        int httpStatus,
        boolean replayed,
        String idempotencyKey) {

    public static <T> IdempotencyExecutionResult<T> fresh(T body, int httpStatus, String idempotencyKey) {
        return new IdempotencyExecutionResult<>(body, httpStatus, false, idempotencyKey);
    }

    public static <T> IdempotencyExecutionResult<T> replayed(T body, int httpStatus, String idempotencyKey) {
        return new IdempotencyExecutionResult<>(body, httpStatus, true, idempotencyKey);
    }
}
