package com.flowguard.backend.modules.messaging.consumer;

import com.flowguard.backend.modules.messaging.config.FlowGuardKafkaProperties;
import com.flowguard.backend.modules.messaging.entity.ProcessedKafkaEvent;
import com.flowguard.backend.modules.messaging.repository.ProcessedKafkaEventRepository;
import com.flowguard.backend.modules.messaging.service.OutboxKafkaRelayService;
import com.flowguard.backend.modules.messaging.service.TransactionEventProcessor;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent, sequence-aware Kafka consumer for {@code flowguard.transactions.events}.
 *
 * <p>Guarantees:</p>
 * <ul>
 *   <li><strong>Idempotency:</strong> Deduplicates via {@code processed_kafka_events} unique
 *       constraint on {@code (event_id, consumer_group)} inside the same DB transaction as
 *       downstream side-effects.</li>
 *   <li><strong>Ordering awareness:</strong> Verifies monotonic per-aggregate
 *       {@code sequenceNumber} progression; stale older sequences are safely ignored.</li>
 *   <li><strong>Failure isolation:</strong> Unhandled processing errors roll back the DB
 *       transaction so {@link org.springframework.kafka.listener.DefaultErrorHandler} retries
 *       and routes poison records to {@code flowguard.transactions.events.dlt}.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "flowguard.kafka", name = "enabled", havingValue = "true")
public class TransactionEventKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(TransactionEventKafkaConsumer.class);

    private final ProcessedKafkaEventRepository processedRepository;
    private final TransactionEventProcessor processor;
    private final FlowGuardKafkaProperties kafkaProperties;
    private final Clock clock;

    public TransactionEventKafkaConsumer(
            ProcessedKafkaEventRepository processedRepository,
            TransactionEventProcessor processor,
            FlowGuardKafkaProperties kafkaProperties,
            Clock clock) {
        this.processedRepository = processedRepository;
        this.processor = processor;
        this.kafkaProperties = kafkaProperties;
        this.clock = clock;
    }

    @Transactional
    @KafkaListener(
            id = "flowguardTransactionEventListener",
            topics = "${flowguard.kafka.topics.transaction-events:flowguard.transactions.events}",
            groupId = "${flowguard.kafka.consumer-group:flowguard-event-processors}",
            containerFactory = "kafkaListenerContainerFactory")
    public void onTransactionEvent(ConsumerRecord<String, String> record) {
        String consumerGroup = kafkaProperties.getConsumerGroup();
        String eventId = readHeader(record, OutboxKafkaRelayService.HEADER_EVENT_ID,
                record.topic() + "-" + record.partition() + "-" + record.offset());
        String aggregateHeader = readHeader(record, OutboxKafkaRelayService.HEADER_AGGREGATE_ID, record.key());
        UUID aggregateId = parseUuidOrDeterministic(aggregateHeader);
        long sequenceNumber = parseSequence(readHeader(record, OutboxKafkaRelayService.HEADER_SEQUENCE_NUMBER, "1"));
        String eventType = readHeader(record, OutboxKafkaRelayService.HEADER_EVENT_TYPE, "UNKNOWN");
        String correlationId = readHeader(
                record, OutboxKafkaRelayService.HEADER_CORRELATION_ID, UUID.randomUUID().toString());

        // 1. Fast-path idempotency check
        if (processedRepository.existsByEventIdAndConsumerGroup(eventId, consumerGroup)) {
            log.info("Skipping duplicate Kafka event id={} group={} offset={}",
                    eventId, consumerGroup, record.offset());
            return;
        }

        // 2. Per-aggregate monotonic ordering check
        long lastSequence = processedRepository.findMaxSequenceNumber(aggregateId, consumerGroup);
        if (sequenceNumber <= lastSequence) {
            log.warn(
                    "Ignoring stale/out-of-order Kafka event id={} aggregateId={} seq={} (lastProcessed={})",
                    eventId,
                    aggregateId,
                    sequenceNumber,
                    lastSequence);
            return;
        }

        // 3. Execute downstream processing (throws on malformed/poison messages -> triggers DLT)
        processor.process(eventId, aggregateId, sequenceNumber, eventType, correlationId, record.value());

        // 4. Persist deduplication marker atomically inside the same transaction
        try {
            processedRepository.saveAndFlush(new ProcessedKafkaEvent(
                    eventId,
                    consumerGroup,
                    record.topic(),
                    record.partition(),
                    record.offset(),
                    aggregateId,
                    sequenceNumber,
                    eventType,
                    Instant.now(clock)));
        } catch (DataIntegrityViolationException duplicateRace) {
            log.info("Concurrent duplicate Kafka event id={} group={} deduplicated by DB constraint",
                    eventId, consumerGroup);
        }
    }

    private String readHeader(ConsumerRecord<String, String> record, String key, String fallback) {
        Header header = record.headers().lastHeader(key);
        if (header == null || header.value() == null) {
            return fallback;
        }
        String decoded = new String(header.value(), StandardCharsets.UTF_8);
        return decoded.isBlank() ? fallback : decoded;
    }

    private UUID parseUuidOrDeterministic(String candidate) {
        if (candidate != null && !candidate.isBlank()) {
            try {
                return UUID.fromString(candidate.trim());
            } catch (IllegalArgumentException ignored) {
                return UUID.nameUUIDFromBytes(candidate.getBytes(StandardCharsets.UTF_8));
            }
        }
        return UUID.randomUUID();
    }

    private long parseSequence(String raw) {
        try {
            long parsed = Long.parseLong(raw.trim());
            return Math.max(1L, parsed);
        } catch (NumberFormatException ex) {
            return 1L;
        }
    }
}
