package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Outbound provider operational metrics sent to the Python FastAPI anomaly detection service.
 */
public record AiProviderMetricsPayload(
        @JsonProperty("provider_code") String providerCode,
        @JsonProperty("failure_frequency") double failureFrequency,
        @JsonProperty("timeout_frequency") double timeoutFrequency,
        @JsonProperty("average_response_time_ms") double averageResponseTimeMs,
        @JsonProperty("base_latency_ms") double baseLatencyMs,
        @JsonProperty("consecutive_failures") int consecutiveFailures,
        @JsonProperty("total_requests") long totalRequests) {}
