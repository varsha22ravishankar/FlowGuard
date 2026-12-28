package com.flowguard.backend.modules.monitoring.client;

/**
 * Thrown internally when the external Python AI anomaly detection service is unreachable,
 * disabled, or returns an unexpected server error. Callers degrade gracefully without
 * interrupting payment processing or mutating transaction states.
 */
public class AiServiceUnavailableException extends RuntimeException {

    public AiServiceUnavailableException(String message) {
        super(message);
    }

    public AiServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
