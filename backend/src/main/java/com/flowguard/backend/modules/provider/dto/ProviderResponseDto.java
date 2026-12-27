package com.flowguard.backend.modules.provider.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.ProviderOperationType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO exposing a recorded outbound provider request and inbound provider response.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProviderResponseDto(
        UUID id,
        UUID transactionId,
        String providerCode,
        ProviderOperationType operationType,
        ProviderOutcome outcome,
        String providerReference,
        Integer httpStatusCode,
        String responseCode,
        String responseMessage,
        long latencyMs,
        String requestPayload,
        String rawPayload,
        Instant receivedAt) {

    public static ProviderResponseDto fromEntity(ProviderResponse entity) {
        return new ProviderResponseDto(
                entity.getId(),
                entity.getTransaction().getId(),
                entity.getPaymentProvider().getCode(),
                entity.getOperationType(),
                entity.getOutcome(),
                entity.getProviderReference(),
                entity.getHttpStatusCode(),
                entity.getResponseCode(),
                entity.getResponseMessage(),
                entity.getLatencyMs(),
                entity.getRequestPayload(),
                entity.getRawPayload(),
                entity.getReceivedAt());
    }
}
