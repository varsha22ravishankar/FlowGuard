package com.flowguard.backend.modules.messaging.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.modules.cache.service.CacheInvalidationService;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Processes validated, deduplicated transaction events consumed from Apache Kafka.
 *
 * <p>Performs asynchronous observability side-effects (audit trail projection and
 * event-driven Redis telemetry cache invalidation). Never mutates authoritative
 * transaction settlement status directly.</p>
 */
@Service
public class TransactionEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(TransactionEventProcessor.class);

    private final AuditLogService auditLogService;
    private final CacheInvalidationService cacheInvalidationService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public TransactionEventProcessor(
            AuditLogService auditLogService,
            CacheInvalidationService cacheInvalidationService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.auditLogService = auditLogService;
        this.cacheInvalidationService = cacheInvalidationService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public void process(
            String eventId,
            UUID aggregateId,
            long sequenceNumber,
            String eventType,
            String correlationId,
            String payload) {
        JsonNode root;
        try {
            root = objectMapper.readTree(payload);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Malformed JSON payload for Kafka event " + eventId, ex);
        }

        // Allow explicit poison-pill verification in automated DLT tests
        if (root.path("simulateFailure").asBoolean(false)
                || root.path("data").path("simulateConsumerFailure").asBoolean(false)) {
            throw new IllegalStateException(
                    "Simulated downstream consumer processing failure for event " + eventId);
        }

        // Event-driven Redis cache invalidation keeps dashboard & provider telemetry fresh
        cacheInvalidationService.evictAllTelemetry();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventId", eventId);
        details.put("eventType", eventType);
        details.put("sequenceNumber", sequenceNumber);
        details.put("source", "KAFKA_CONSUMER");

        auditLogService.record(
                "KAFKA_EVENT_CONSUMER",
                "KAFKA_EVENT_CONSUMED",
                "Transaction",
                aggregateId,
                correlationId,
                details,
                Instant.now(clock));

        log.debug(
                "Processed Kafka transaction event id={} aggregateId={} seq={} type={}",
                eventId,
                aggregateId,
                sequenceNumber,
                eventType);
    }
}
