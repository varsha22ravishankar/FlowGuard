package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Base runtime exception for domain-level failures in FlowGuard.
 * Carries a machine-readable {@code errorCode} and HTTP status so the
 * centralized exception handler can translate domain errors consistently.
 */
public abstract class FlowGuardException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    protected FlowGuardException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
