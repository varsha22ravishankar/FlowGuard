package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

public class IdempotencyConflictException extends FlowGuardException {

    public IdempotencyConflictException(String idempotencyKey) {
        super(
                HttpStatus.CONFLICT,
                "IDEMPOTENCY_CONFLICT",
                "Idempotency key '" + idempotencyKey + "' was already used with a different request payload");
    }
}
