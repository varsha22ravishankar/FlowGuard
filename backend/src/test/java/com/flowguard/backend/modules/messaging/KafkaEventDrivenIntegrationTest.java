package com.flowguard.backend.modules.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.messaging.entity.ProcessedKafkaEvent;
import com.flowguard.backend.modules.messaging.repository.ProcessedKafkaEventRepository;
import com.flowguard.backend.modules.messaging.service.OutboxKafkaRelayService;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import com.flowguard.backend.modules.monitoring.entity.OutboxEvent;
import com.flowguard.backend.modules.monitoring.repository.AnomalyAlertRepository;
import com.flowguard.backend.modules.monitoring.repository.AuditLogRepository;
import com.flowguard.backend.modules.monitoring.repository.OutboxEventRepository;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end integration tests running against a real in-process {@link EmbeddedKafka} broker:
 * <ul>
 *   <li>Transactional Outbox relay -> Kafka producer -> ordered partition delivery -> idempotent consumer</li>
 *   <li>Duplicate delivery deduplication via {@code processed_kafka_events}</li>
 *   <li>Consumer failure retries -> Dead-Letter Topic ({@code .dlt}) routing -> operator alert persistence</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(
        kraft = true,
        partitions = 3,
        topics = {
            "flowguard.transactions.events",
            "flowguard.transactions.recovery",
            "flowguard.transactions.anomalies",
            "flowguard.transactions.events.dlt",
            "flowguard.transactions.recovery.dlt",
            "flowguard.transactions.anomalies.dlt"
        })
@TestPropertySource(
        properties = {
            "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
            "flowguard.kafka.enabled=true",
            "flowguard.kafka.outbox-relay-enabled=false",
            "flowguard.kafka.consumer-group=flowguard-test-processors",
            "flowguard.kafka.consumer-retry-attempts=1",
            "flowguard.kafka.consumer-retry-backoff-ms=50"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class KafkaEventDrivenIntegrationTest {

    private static final String CONSUMER_GROUP = "flowguard-test-processors";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ProcessedKafkaEventRepository processedKafkaEventRepository;

    @Autowired
    private AnomalyAlertRepository anomalyAlertRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    private String providerCode;

    @BeforeEach
    void setUp() {
        providerCode = "KAFKA_SIM_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                providerCode,
                "Kafka Event Test Provider",
                ProviderStatus.ACTIVE,
                100,
                new BigDecimal("0.0000"),
                new BigDecimal("0.0000"),
                3));
    }

    @Test
    void outboxRelayPublishesOrderedEventsAndConsumerIsStrictlyIdempotent() throws Exception {
        // 1. Create and process a real transaction (writes OutboxEvent rows atomically in PostgreSQL)
        MvcResult createRes = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 550.00,
                                  "currency": "USD",
                                  "providerCode": "%s",
                                  "payerIdentifier": "sim-kafka-payer",
                                  "payeeIdentifier": "sim-kafka-payee"
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isCreated())
                .andReturn();

        UUID txId = UUID.fromString(objectMapper.readTree(createRes.getResponse().getContentAsString())
                .path("data").path("id").asText());

        mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "simulationScenario": "SUCCESS" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));

        List<OutboxEvent> pendingBefore = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc("Transaction", txId);
        assertThat(pendingBefore).hasSizeGreaterThanOrEqualTo(4);
        assertThat(pendingBefore).allMatch(e -> e.getStatus() == OutboxEventStatus.PENDING);

        // 2. Trigger Transactional Outbox -> Kafka relay via REST API
        mockMvc.perform(post("/api/v1/messaging/outbox/relay"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.publishedCount").value(pendingBefore.size()))
                .andExpect(jsonPath("$.data.failedCount").value(0));

        List<OutboxEvent> afterRelay = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc("Transaction", txId);
        assertThat(afterRelay).allMatch(e -> e.getStatus() == OutboxEventStatus.PUBLISHED);
        assertThat(afterRelay).allMatch(e -> e.getPublishedAt() != null);

        // 3. Wait for Kafka consumer to process all events in strict per-aggregate order
        awaitCondition(
                Duration.ofSeconds(15),
                () -> processedKafkaEventRepository
                                .findByAggregateIdAndConsumerGroupOrderBySequenceNumberAsc(txId, CONSUMER_GROUP)
                                .size()
                        >= pendingBefore.size());

        List<ProcessedKafkaEvent> consumed = processedKafkaEventRepository
                .findByAggregateIdAndConsumerGroupOrderBySequenceNumberAsc(txId, CONSUMER_GROUP);
        assertThat(consumed).hasSize(pendingBefore.size());

        // Strict sequence ordering: 1, 2, 3, 4...
        for (int i = 0; i < consumed.size(); i++) {
            assertThat(consumed.get(i).getSequenceNumber()).isEqualTo(i + 1L);
        }
        // All events for the same transaction landed on the exact same Kafka partition
        int expectedPartition = consumed.get(0).getPartitionNum();
        assertThat(consumed).allMatch(e -> e.getPartitionNum() == expectedPartition);

        long consumedAuditBeforeDuplicate = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("Transaction", txId)
                .stream()
                .filter(a -> "KAFKA_EVENT_CONSUMED".equals(a.getAction()))
                .count();
        assertThat(consumedAuditBeforeDuplicate).isEqualTo(pendingBefore.size());

        // 4. Verify Idempotency: re-deliver an already processed event to Kafka
        OutboxEvent firstEvent = afterRelay.get(0);
        ProducerRecord<String, String> duplicateRecord = new ProducerRecord<>(
                "flowguard.transactions.events", firstEvent.getPartitionKey(), firstEvent.getPayload());
        duplicateRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_EVENT_ID,
                firstEvent.getId().toString().getBytes(StandardCharsets.UTF_8)));
        duplicateRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_AGGREGATE_ID,
                txId.toString().getBytes(StandardCharsets.UTF_8)));
        duplicateRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_SEQUENCE_NUMBER,
                String.valueOf(firstEvent.getSequenceNumber()).getBytes(StandardCharsets.UTF_8)));
        duplicateRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_EVENT_TYPE,
                firstEvent.getEventType().getBytes(StandardCharsets.UTF_8)));
        kafkaTemplate.send(duplicateRecord).get(10, TimeUnit.SECONDS);

        // Give the listener time to receive and deduplicate the duplicate delivery
        Thread.sleep(600);

        assertThat(processedKafkaEventRepository
                        .findByAggregateIdAndConsumerGroupOrderBySequenceNumberAsc(txId, CONSUMER_GROUP))
                .hasSize(pendingBefore.size());
        long consumedAuditAfterDuplicate = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("Transaction", txId)
                .stream()
                .filter(a -> "KAFKA_EVENT_CONSUMED".equals(a.getAction()))
                .count();
        assertThat(consumedAuditAfterDuplicate).isEqualTo(consumedAuditBeforeDuplicate);

        // 5. Verify messaging status endpoint reports live Kafka telemetry
        mockMvc.perform(get("/api/v1/messaging/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.kafkaEnabled").value(true))
                .andExpect(jsonPath("$.data.topics.length()").value(6));
    }

    @Test
    void failedConsumerMessageRoutesToDeadLetterTopicAndCreatesAlert() throws Exception {
        String poisonEventId = "poison-" + UUID.randomUUID();
        UUID fakeAggregateId = UUID.randomUUID();
        String poisonPayload = """
                {
                  "aggregateType": "Transaction",
                  "aggregateId": "%s",
                  "sequenceNumber": 1,
                  "eventType": "STATUS_CHANGED",
                  "simulateFailure": true
                }
                """.formatted(fakeAggregateId);

        ProducerRecord<String, String> poisonRecord = new ProducerRecord<>(
                "flowguard.transactions.events", fakeAggregateId.toString(), poisonPayload);
        poisonRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_EVENT_ID, poisonEventId.getBytes(StandardCharsets.UTF_8)));
        poisonRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_AGGREGATE_ID,
                fakeAggregateId.toString().getBytes(StandardCharsets.UTF_8)));
        poisonRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_SEQUENCE_NUMBER, "1".getBytes(StandardCharsets.UTF_8)));
        poisonRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_EVENT_TYPE, "STATUS_CHANGED".getBytes(StandardCharsets.UTF_8)));
        poisonRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_CORRELATION_ID, "cid-dlt-test".getBytes(StandardCharsets.UTF_8)));

        kafkaTemplate.send(poisonRecord).get(10, TimeUnit.SECONDS);

        // Wait for retries to exhaust, route to flowguard.transactions.events.dlt, and DLT consumer to alert
        awaitCondition(
                Duration.ofSeconds(15),
                () -> anomalyAlertRepository.findAll().stream()
                        .anyMatch(a -> "KAFKA_DLT_MESSAGE".equals(a.getAlertType())
                                && a.getSummary().contains(poisonEventId)));

        AnomalyAlert dltAlert = anomalyAlertRepository.findAll().stream()
                .filter(a -> "KAFKA_DLT_MESSAGE".equals(a.getAlertType())
                        && a.getSummary().contains(poisonEventId))
                .findFirst()
                .orElseThrow();

        assertThat(dltAlert.getMetadata()).contains("flowguard.transactions.events.dlt");
        assertThat(processedKafkaEventRepository.existsByEventIdAndConsumerGroup(poisonEventId, CONSUMER_GROUP))
                .isFalse();
        assertThat(processedKafkaEventRepository.existsByEventIdAndConsumerGroup(
                        poisonEventId, CONSUMER_GROUP + "-dlt"))
                .isTrue();

        // Re-deliver the exact same poison record directly to DLT to prove DeadLetterTopicConsumer idempotency
        ProducerRecord<String, String> duplicateDltRecord = new ProducerRecord<>(
                "flowguard.transactions.events.dlt", fakeAggregateId.toString(), poisonPayload);
        duplicateDltRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_EVENT_ID, poisonEventId.getBytes(StandardCharsets.UTF_8)));
        duplicateDltRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_AGGREGATE_ID,
                fakeAggregateId.toString().getBytes(StandardCharsets.UTF_8)));
        duplicateDltRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_SEQUENCE_NUMBER, "1".getBytes(StandardCharsets.UTF_8)));
        duplicateDltRecord.headers().add(new RecordHeader(
                OutboxKafkaRelayService.HEADER_EVENT_TYPE, "STATUS_CHANGED".getBytes(StandardCharsets.UTF_8)));
        kafkaTemplate.send(duplicateDltRecord).get(10, TimeUnit.SECONDS);

        Thread.sleep(600);

        long matchingDltAlerts = anomalyAlertRepository.findAll().stream()
                .filter(a -> "KAFKA_DLT_MESSAGE".equals(a.getAlertType())
                        && a.getSummary().contains(poisonEventId))
                .count();
        assertThat(matchingDltAlerts).isEqualTo(1L);
    }

    private void awaitCondition(Duration timeout, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(150);
        }
        assertThat(condition.getAsBoolean())
                .as("Timed out waiting for asynchronous Kafka condition after " + timeout)
                .isTrue();
    }
}
