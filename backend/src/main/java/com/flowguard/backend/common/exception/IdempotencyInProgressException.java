package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a concurrent duplicate request carrying the same {@code Idempotency-Key}
 * arrives while the original request is still in flight and has not completed within
 * the bounded wait window.
 */
public class IdempotencyInProgressException extends FlowGuardException {

    public IdempotencyInProgressException(String idempotencyKey) {
        super(
                HttpStatus.CONFLICT,
                "IDEMPOTENCY_IN_PROGRESS",
                "A request with Idempotency-Key '" + idempotencyKey
                        + "' is currently being processed. Please retry shortly.");
    }
}
