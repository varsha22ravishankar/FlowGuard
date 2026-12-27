package com.flowguard.backend.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a requested payment provider is disabled or inactive and cannot accept
 * new transactions.
 */
public class ProviderUnavailableException extends FlowGuardException {

    public ProviderUnavailableException(String providerCode) {
        super(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "PROVIDER_UNAVAILABLE",
                "Payment provider '" + providerCode + "' is currently unavailable");
    }
}
