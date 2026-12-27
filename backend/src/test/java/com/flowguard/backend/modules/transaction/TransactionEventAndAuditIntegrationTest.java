package com.flowguard.backend.modules.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.modules.monitoring.entity.AuditLog;
import com.flowguard.backend.modules.monitoring.entity.OutboxEvent;
import com.flowguard.backend.modules.monitoring.repository.AuditLogRepository;
import com.flowguard.backend.modules.monitoring.repository.OutboxEventRepository;
import com.flowguard.backend.modules.monitoring.service.OutboxService;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies deterministic event ordering, append-only audit immutability, provider
 * response & retry attempt tracking, transactional outbox alignment, and unified
 * chronological history retrieval APIs.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TransactionEventAndAuditIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    void recordsOrderedEventsRetryAttemptsProviderResponsesAuditLogsAndOutboxAtomically() throws Exception {
        String providerCode = "UPI_HIST_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                providerCode,
                "History & Outbox Test Rail",
                ProviderStatus.ACTIVE,
                60,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                3));

        // 1. Create transaction
        String createBody = """
                {
                  "amount": 1450.00,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "hist@flowsim",
                  "payeeIdentifier": "merchant@flowsim",
                  "metadata": {"invoice": "INV-HIST-1"}
                }
                """.formatted(providerCode);

        MvcResult createRes = mockMvc.perform(post("/api/v1/transactions")
                        .header("X-Correlation-Id", "cid-hist-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();

        UUID txId = UUID.fromString(
                objectMapper.readTree(createRes.getResponse().getContentAsString())
                        .get("data").get("id").asText());

        // 2. First dispatch -> TIMEOUT_THEN_FAILURE -> RECONCILIATION_REQUIRED
        mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                        .header("X-Correlation-Id", "cid-hist-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"TIMEOUT_THEN_FAILURE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"));

        // 3. Verify -> confirmed FAILED
        mockMvc.perform(post("/api/v1/transactions/{id}/verify", txId)
                        .header("X-Correlation-Id", "cid-hist-003"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"));

        // 4. Verified retry dispatch -> SUCCESS (records RetryAttempt #1 + RETRY_EXECUTED event)
        mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                        .header("X-Correlation-Id", "cid-hist-004")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"SUCCESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.retryCount").value(1));

        // 5. Verify strict monotonic event ordering (1..N) via GET /events
        MvcResult eventsRes = mockMvc.perform(get("/api/v1/transactions/{id}/events", txId))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode eventsJson = objectMapper.readTree(eventsRes.getResponse().getContentAsString()).get("data");
        assertThat(eventsJson.size()).isEqualTo(14);
        for (int i = 0; i < eventsJson.size(); i++) {
            assertThat(eventsJson.get(i).get("sequenceNumber").asLong()).isEqualTo(i + 1L);
            assertThat(eventsJson.get(i).get("metadata").isObject()).isTrue();
        }
        assertThat(eventsJson.get(0).get("eventType").asText()).isEqualTo(EventType.TRANSACTION_CREATED.name());
        assertThat(eventsJson.get(eventsJson.size() - 1).get("toStatus").asText()).isEqualTo("SUCCESS");

        // 6. Verify eventType filtering on GET /events?eventType=RETRY_EXECUTED
        mockMvc.perform(get("/api/v1/transactions/{id}/events", txId)
                        .param("eventType", "RETRY_EXECUTED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].metadata.attemptNumber").value(1));

        // 7. Verify unified chronological history endpoint combines all 5 views
        mockMvc.perform(get("/api/v1/transactions/{id}/history", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transaction.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.events", hasSize(14)))
                .andExpect(jsonPath("$.data.providerResponses", hasSize(3)))
                .andExpect(jsonPath("$.data.retryAttempts", hasSize(1)))
                .andExpect(jsonPath("$.data.retryAttempts[0].attemptNumber").value(1))
                .andExpect(jsonPath("$.data.retryAttempts[0].status").value(RetryStatus.SUCCEEDED.name()))
                .andExpect(jsonPath("$.data.auditLogs", hasSize(4)));

        // 8. Verify Transactional Outbox has 1:1 ordered entries ready for future Kafka partitioning
        List<OutboxEvent> outboxEvents = outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc("Transaction", txId);
        assertThat(outboxEvents).hasSize(14);
        for (int i = 0; i < outboxEvents.size(); i++) {
            OutboxEvent oe = outboxEvents.get(i);
            assertThat(oe.getSequenceNumber()).isEqualTo(i + 1L);
            assertThat(oe.getPartitionKey()).isEqualTo(txId.toString());
            assertThat(oe.getTopic()).isEqualTo(OutboxService.TRANSACTION_EVENTS_TOPIC);
            assertThat(oe.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
            assertThat(oe.getPayload()).contains(txId.toString());
        }

        // Also verify REST inspection endpoints for outbox and global audit-log search
        mockMvc.perform(get("/api/v1/transactions/{id}/outbox-events", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(14)))
                .andExpect(jsonPath("$.data[0].topic").value(OutboxService.TRANSACTION_EVENTS_TOPIC));

        mockMvc.perform(get("/api/v1/audit-logs")
                        .param("entityType", "Transaction")
                        .param("entityId", txId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(4));
    }

    @Test
    void enforcesAppendOnlyImmutabilityOnTransactionEventsAndAuditLogs() throws Exception {
        String providerCode = "UPI_IMMUT_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                providerCode,
                "Immutability Test Rail",
                ProviderStatus.ACTIVE,
                20,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                1));

        MvcResult createRes = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 100.00,
                                  "currency": "INR",
                                  "providerCode": "%s",
                                  "payerIdentifier": "a@flowsim",
                                  "payeeIdentifier": "b@flowsim"
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isCreated())
                .andReturn();

        UUID txId = UUID.fromString(
                objectMapper.readTree(createRes.getResponse().getContentAsString())
                        .get("data").get("id").asText());

        TransactionEvent event = transactionEventRepository
                .findByTransactionIdOrderBySequenceNumberAsc(txId).get(0);
        assertThatThrownBy(() -> {
            entityManager.remove(event);
            entityManager.flush();
        }).isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("append-only");

        AuditLog auditLog = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtAsc("Transaction", txId).get(0);
        assertThatThrownBy(() -> {
            entityManager.remove(auditLog);
            entityManager.flush();
        }).isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("append-only");
    }
}
