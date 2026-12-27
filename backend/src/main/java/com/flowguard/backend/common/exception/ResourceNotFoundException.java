package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

public class ResourceNotFoundException extends FlowGuardException {

    public ResourceNotFoundException(String resourceName, Object identifier) {
        super(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                resourceName + " not found with identifier: " + identifier);
    }
}
