package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when client-supplied query or request semantics fail domain validation
 * (for example, inverted filter bounds or unsupported sort fields).
 */
public class BadRequestException extends FlowGuardException {

    public BadRequestException(String message) {
        super(HttpStatus.BAD_REQUEST, "BAD_REQUEST", message);
    }
}
