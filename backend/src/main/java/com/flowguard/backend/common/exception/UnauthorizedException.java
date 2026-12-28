package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

public class UnauthorizedException extends FlowGuardException {

    public UnauthorizedException(String message) {
        super(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", message);
    }
}
