package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/**
 * Outbound sanitized feature vector sent to the Python FastAPI anomaly detection service.
 * Never includes real banking credentials, account numbers, or PII.
 */
public record AiTransactionFeaturePayload(
        @JsonProperty("transaction_id") String transactionId,
        @JsonProperty("reference_code") String referenceCode,
        @JsonProperty("provider_code") String providerCode,
        @JsonProperty("amount") BigDecimal amount,
        @JsonProperty("currency") String currency,
        @JsonProperty("processing_duration_ms") double processingDurationMs,
        @JsonProperty("retry_count") int retryCount,
        @JsonProperty("provider_failure_frequency") double providerFailureFrequency,
        @JsonProperty("provider_response_time_ms") double providerResponseTimeMs,
        @JsonProperty("provider_timeout_frequency") double providerTimeoutFrequency,
        @JsonProperty("transaction_status") String transactionStatus) {}
