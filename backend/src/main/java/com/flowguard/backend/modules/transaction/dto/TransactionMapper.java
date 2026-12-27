package com.flowguard.backend.modules.transaction.dto;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import java.util.Collections;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Maps between {@link Transaction} / {@link TransactionEvent} persistence entities
 * and their public API DTOs, handling JSON metadata serialization safely.
 */
@Component
public class TransactionMapper {

    private static final Logger log = LoggerFactory.getLogger(TransactionMapper.class);
    private static final TypeReference<Map<String, Object>> METADATA_TYPE = new TypeReference<>() {};

    private final ObjectMapper objectMapper;

    public TransactionMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String serializeMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException ex) {
            throw new BadRequestException("Transaction metadata could not be serialized to JSON");
        }
    }

    public Map<String, Object> deserializeMetadata(String rawMetadata) {
        if (rawMetadata == null || rawMetadata.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(rawMetadata, METADATA_TYPE);
        } catch (JsonProcessingException ex) {
            log.warn("Failed to deserialize transaction metadata JSON: {}", ex.getMessage());
            return Collections.emptyMap();
        }
    }

    public TransactionResponse toResponse(Transaction tx) {
        return new TransactionResponse(
                tx.getId(),
                tx.getReferenceCode(),
                tx.getIdempotencyKey(),
                tx.getPaymentProvider().getCode(),
                tx.getPaymentProvider().getName(),
                tx.getPayerIdentifier(),
                tx.getPayeeIdentifier(),
                tx.getAmount(),
                tx.getCurrency(),
                tx.getStatus(),
                tx.getStatus().allowedTransitions(),
                tx.getProviderTransactionRef(),
                tx.getCorrelationId(),
                tx.getFailureReason(),
                tx.getRetryCount(),
                deserializeMetadata(tx.getMetadata()),
                tx.getCompletedAt(),
                tx.getCreatedAt(),
                tx.getUpdatedAt());
    }

    public TransactionEventResponse toEventResponse(TransactionEvent event) {
        return new TransactionEventResponse(
                event.getId(),
                event.getTransaction().getId(),
                event.getSequenceNumber(),
                event.getEventType(),
                event.getFromStatus(),
                event.getToStatus(),
                event.getCorrelationId(),
                event.getActor(),
                event.getDetails(),
                deserializeMetadata(event.getMetadata()),
                event.getOccurredAt());
    }
}
