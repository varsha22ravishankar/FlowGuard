package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

public class ForbiddenException extends FlowGuardException {

    public ForbiddenException(String message) {
        super(HttpStatus.FORBIDDEN, "FORBIDDEN", message);
    }
}
