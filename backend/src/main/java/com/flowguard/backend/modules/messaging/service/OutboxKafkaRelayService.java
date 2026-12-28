package com.flowguard.backend.modules.messaging.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.modules.messaging.config.FlowGuardKafkaProperties;
import com.flowguard.backend.modules.messaging.dto.OutboxRelaySummary;
import com.flowguard.backend.modules.monitoring.entity.OutboxEvent;
import com.flowguard.backend.modules.monitoring.repository.OutboxEventRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional Outbox Relay that publishes PostgreSQL {@link OutboxEvent} rows to Apache Kafka
 * in strict per-aggregate order.
 *
 * <p><strong>Ordering & Reliability Invariants:</strong></p>
 * <ul>
 *   <li>All events for a transaction use {@code partitionKey = aggregateId} so Kafka hashes
 *       every lifecycle event for the same transaction onto the exact same partition.</li>
 *   <li>Events are polled ordered by {@code createdAt ASC, sequenceNumber ASC}.</li>
 *   <li>If event {@code #N} for aggregate {@code A} fails to publish, subsequent events
 *       {@code #N+1} for aggregate {@code A} are skipped in the same cycle so out-of-order
 *       publication can never occur.</li>
 *   <li>Publishes recovery and anomaly events to dedicated secondary domain topics as well as
 *       the canonical transaction event stream.</li>
 * </ul>
 */
@Service
public class OutboxKafkaRelayService {

    public static final String HEADER_EVENT_ID = "X-Outbox-Event-Id";
    public static final String HEADER_AGGREGATE_ID = "X-Aggregate-Id";
    public static final String HEADER_SEQUENCE_NUMBER = "X-Sequence-Number";
    public static final String HEADER_EVENT_TYPE = "X-Event-Type";
    public static final String HEADER_CORRELATION_ID = "X-Correlation-Id";

    private static final Logger log = LoggerFactory.getLogger(OutboxKafkaRelayService.class);

    private final OutboxEventRepository outboxEventRepository;
    private final FlowGuardKafkaProperties kafkaProperties;
    private final Optional<KafkaTemplate<String, String>> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public OutboxKafkaRelayService(
            OutboxEventRepository outboxEventRepository,
            FlowGuardKafkaProperties kafkaProperties,
            Optional<KafkaTemplate<String, String>> kafkaTemplate,
            ObjectMapper objectMapper,
            Clock clock) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaProperties = kafkaProperties;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public OutboxRelaySummary relayPendingEvents() {
        Instant now = Instant.now(clock);
        if (!kafkaProperties.isEnabled() || kafkaTemplate.isEmpty()) {
            long pending = outboxEventRepository.countByStatus(OutboxEventStatus.PENDING);
            return new OutboxRelaySummary(now, 0, 0, 0, 0, pending);
        }

        KafkaTemplate<String, String> template = kafkaTemplate.get();
        int batchSize = Math.max(1, Math.min(kafkaProperties.getOutboxBatchSize(), 200));
        List<OutboxEvent> pendingEvents = outboxEventRepository
                .findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAscSequenceNumberAsc(
                        OutboxEventStatus.PENDING, now, PageRequest.of(0, batchSize));

        int published = 0;
        int failed = 0;
        int skippedOrdering = 0;
        Set<UUID> blockedAggregates = new HashSet<>();

        for (OutboxEvent event : pendingEvents) {
            if (blockedAggregates.contains(event.getAggregateId())) {
                skippedOrdering++;
                continue;
            }

            try {
                String primaryTopic = resolvePrimaryTopic(event);
                ProducerRecord<String, String> primaryRecord = buildRecord(primaryTopic, event);
                template.send(primaryRecord).get(10, TimeUnit.SECONDS);

                String secondaryTopic = resolveSecondaryTopic(event.getEventType());
                if (secondaryTopic != null && !secondaryTopic.equals(primaryTopic)) {
                    ProducerRecord<String, String> secondaryRecord = buildRecord(secondaryTopic, event);
                    template.send(secondaryRecord).get(10, TimeUnit.SECONDS);
                }

                event.setStatus(OutboxEventStatus.PUBLISHED);
                event.setPublishedAt(Instant.now(clock));
                event.setLastError(null);
                outboxEventRepository.save(event);
                published++;
            } catch (Exception ex) {
                failed++;
                blockedAggregates.add(event.getAggregateId());

                int nextRetry = event.getRetryCount() + 1;
                event.setRetryCount(nextRetry);
                event.setLastError(truncateError(ex.getMessage()));
                if (nextRetry >= kafkaProperties.getOutboxMaxRetries()) {
                    event.setStatus(OutboxEventStatus.FAILED);
                    log.error(
                            "Outbox event id={} aggregateId={} seq={} exhausted {} publish attempts: {}",
                            event.getId(),
                            event.getAggregateId(),
                            event.getSequenceNumber(),
                            nextRetry,
                            ex.getMessage());
                } else {
                    long backoffMs = Math.min(60_000L, (1L << Math.min(nextRetry, 6)) * 1000L);
                    event.setNextAttemptAt(Instant.now(clock).plusMillis(backoffMs));
                    log.warn(
                            "Outbox event id={} aggregateId={} seq={} publish failed (attempt {}), retrying in {}ms: {}",
                            event.getId(),
                            event.getAggregateId(),
                            event.getSequenceNumber(),
                            nextRetry,
                            backoffMs,
                            ex.getMessage());
                }
                outboxEventRepository.save(event);
            }
        }

        long remaining = outboxEventRepository.countByStatus(OutboxEventStatus.PENDING);
        return new OutboxRelaySummary(now, pendingEvents.size(), published, failed, skippedOrdering, remaining);
    }

    private ProducerRecord<String, String> buildRecord(String topic, OutboxEvent event) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(topic, event.getPartitionKey(), event.getPayload());
        addHeader(record, HEADER_EVENT_ID, event.getId().toString());
        addHeader(record, HEADER_AGGREGATE_ID, event.getAggregateId().toString());
        addHeader(record, HEADER_SEQUENCE_NUMBER, String.valueOf(event.getSequenceNumber()));
        addHeader(record, HEADER_EVENT_TYPE, event.getEventType());
        addHeader(record, HEADER_CORRELATION_ID, extractCorrelationId(event.getHeaders()));
        return record;
    }

    private void addHeader(ProducerRecord<String, String> record, String key, String value) {
        if (value != null) {
            record.headers().add(new RecordHeader(key, value.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private String resolvePrimaryTopic(OutboxEvent event) {
        String configuredTxTopic = kafkaProperties.getTopics().getTransactionEvents();
        if (event.getTopic() == null || event.getTopic().isBlank()
                || "flowguard.transactions.events".equals(event.getTopic())) {
            return configuredTxTopic;
        }
        return event.getTopic();
    }

    private String resolveSecondaryTopic(String eventType) {
        if (EventType.RETRY_SCHEDULED.name().equals(eventType)
                || EventType.RETRY_EXECUTED.name().equals(eventType)
                || EventType.DEAD_LETTERED.name().equals(eventType)) {
            return kafkaProperties.getTopics().getRecoveryEvents();
        }
        if (EventType.ANOMALY_DETECTED.name().equals(eventType)) {
            return kafkaProperties.getTopics().getAnomalyEvents();
        }
        return null;
    }

    private String extractCorrelationId(String headersJson) {
        if (headersJson == null || headersJson.isBlank()) {
            return UUID.randomUUID().toString();
        }
        try {
            JsonNode node = objectMapper.readTree(headersJson);
            String cid = node.path("correlationId").asText("");
            return !cid.isBlank() ? cid : UUID.randomUUID().toString();
        } catch (Exception ignored) {
            return UUID.randomUUID().toString();
        }
    }

    private String truncateError(String message) {
        if (message == null || message.isBlank()) {
            return "Unknown Kafka publish error";
        }
        return message.length() > 500 ? message.substring(0, 497) + "..." : message;
    }
}
