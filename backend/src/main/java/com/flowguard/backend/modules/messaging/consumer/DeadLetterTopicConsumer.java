package com.flowguard.backend.modules.messaging.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.modules.messaging.service.OutboxKafkaRelayService;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import com.flowguard.backend.modules.monitoring.repository.AnomalyAlertRepository;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumes messages routed to the Kafka Dead-Letter Topic ({@code flowguard.transactions.events.dlt})
 * after retry exhaustion and persists operator-visible alerts and immutable audit trails.
 */
@Component
@ConditionalOnProperty(prefix = "flowguard.kafka", name = "enabled", havingValue = "true")
public class DeadLetterTopicConsumer {

    private static final Logger log = LoggerFactory.getLogger(DeadLetterTopicConsumer.class);

    private final AnomalyAlertRepository anomalyAlertRepository;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public DeadLetterTopicConsumer(
            AnomalyAlertRepository anomalyAlertRepository,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.anomalyAlertRepository = anomalyAlertRepository;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    @KafkaListener(
            id = "flowguardTransactionDltListener",
            topics = "${flowguard.kafka.topics.transaction-events:flowguard.transactions.events}${flowguard.kafka.topics.dlt-suffix:.dlt}",
            groupId = "${flowguard.kafka.consumer-group:flowguard-event-processors}-dlt",
            containerFactory = "kafkaListenerContainerFactory")
    public void onDeadLetterMessage(ConsumerRecord<String, String> record) {
        Instant now = Instant.now(clock);
        String eventId = readHeader(record, OutboxKafkaRelayService.HEADER_EVENT_ID, "unknown");
        String eventType = readHeader(record, OutboxKafkaRelayService.HEADER_EVENT_TYPE, "UNKNOWN");
        String originalTopic = readHeader(record, KafkaHeaders.DLT_ORIGINAL_TOPIC, record.topic());
        String exceptionMessage = readHeader(record, KafkaHeaders.DLT_EXCEPTION_MESSAGE, "Consumer processing failed");
        String correlationId = readHeader(
                record, OutboxKafkaRelayService.HEADER_CORRELATION_ID, UUID.randomUUID().toString());

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "KAFKA_DEAD_LETTER_TOPIC");
        metadata.put("dltTopic", record.topic());
        metadata.put("originalTopic", originalTopic);
        metadata.put("partition", record.partition());
        metadata.put("offset", record.offset());
        metadata.put("eventId", eventId);
        metadata.put("eventType", eventType);
        metadata.put("key", record.key());
        metadata.put("exceptionMessage", exceptionMessage);

        String summary = "Kafka DLT captured failed event " + eventId + " (" + eventType + "): " + exceptionMessage;
        if (summary.length() > 500) {
            summary = summary.substring(0, 497) + "...";
        }

        AnomalyAlert alert = anomalyAlertRepository.save(new AnomalyAlert(
                null,
                null,
                "KAFKA_DLT_MESSAGE",
                AnomalySeverity.HIGH,
                AnomalyAlertStatus.OPEN,
                new BigDecimal("0.9500"),
                summary,
                toJson(metadata),
                now));

        auditLogService.record(
                "KAFKA_DLT_CONSUMER",
                "KAFKA_MESSAGE_DEAD_LETTERED",
                "AnomalyAlert",
                alert.getId(),
                correlationId,
                metadata,
                now);

        log.error(
                "Captured dead-letter Kafka record topic={} partition={} offset={} eventId={} alertId={}",
                record.topic(),
                record.partition(),
                record.offset(),
                eventId,
                alert.getId());
    }

    private String readHeader(ConsumerRecord<String, String> record, String key, String fallback) {
        Header header = record.headers().lastHeader(key);
        if (header == null || header.value() == null) {
            return fallback;
        }
        String decoded = new String(header.value(), StandardCharsets.UTF_8);
        return decoded.isBlank() ? fallback : decoded;
    }

    private String toJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
