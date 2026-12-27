package com.flowguard.backend.modules.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.CircuitBreakerState;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderOperationType;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.repository.ProviderResponseRepository;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker;
import com.flowguard.backend.modules.recovery.repository.RetryAttemptRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Full-stack integration & concurrency tests for FlowGuard's Failure Management and
 * Controlled Recovery Engine: retry limits & exponential backoff, DLQ routing, provider
 * outages & circuit-breaker deferral, uncertain-state verification safety, and
 * multi-threaded concurrent recovery serialization.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecoveryIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private RetryAttemptRepository retryAttemptRepository;

    @Autowired
    private ProviderResponseRepository providerResponseRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private ProviderCircuitBreaker circuitBreaker;

    @Test
    void retryLimitsExponentialBackoffAndDeadLetterQueueRoutingWorkEndToEnd() throws Exception {
        String providerCode = createProvider(2); // max 2 retries
        String txId = createAndProcess(providerCode, "300.00", "FAILURE", "FAILED");

        // Schedule attempt #1 -> backoff 1000ms
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/schedule", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("RETRY_SCHEDULED"))
                .andExpect(jsonPath("$.data.attemptNumber").value(1))
                .andExpect(jsonPath("$.data.backoffDelayMs").value(1000));

        // Respects backoff window when ignoreBackoffWindow=false
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", txId)
                        .param("simulationScenario", "FAILURE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("NOT_DUE_YET"));

        // Reset circuit breaker between controlled retry exhaustion steps so breaker does not block limit test
        circuitBreaker.reset(providerCode);

        // Execute attempt #1 (fails) -> schedules attempt #2 with 2x exponential backoff (2000ms)
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", txId)
                        .param("simulationScenario", "FAILURE")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("RETRY_FAILED_RESCHEDULED"))
                .andExpect(jsonPath("$.data.attemptNumber").value(2))
                .andExpect(jsonPath("$.data.backoffDelayMs").value(2000));

        circuitBreaker.reset(providerCode);

        // Execute attempt #2 (fails) -> max retries (2) exhausted -> routed to Dead Letter Queue
        MvcResult dlqRes = mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", txId)
                        .param("simulationScenario", "FAILURE")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("DEAD_LETTERED"))
                .andExpect(jsonPath("$.data.deadLetterId").isNotEmpty())
                .andReturn();

        String dlqId = objectMapper.readTree(dlqRes.getResponse().getContentAsString())
                .get("data").get("deadLetterId").asText();

        // Confirm retry attempts tracked cleanly
        mockMvc.perform(get("/api/v1/recovery/transactions/{id}/retries", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].backoffDelayMs").value(1000))
                .andExpect(jsonPath("$.data[1].backoffDelayMs").value(2000));

        // Confirm DEAD_LETTERED event recorded
        assertThat(transactionEventRepository.findByTransactionIdOrderBySequenceNumberAsc(UUID.fromString(txId)))
                .extracting(e -> e.getEventType())
                .contains(EventType.RETRY_SCHEDULED, EventType.RETRY_EXECUTED, EventType.DEAD_LETTERED);

        // Confirm DLQ entry visible and resolvable by operator
        mockMvc.perform(get("/api/v1/recovery/dlq").param("status", "OPEN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id == '" + dlqId + "')].failureCategory")
                        .value("MAX_RETRIES_EXCEEDED"));

        mockMvc.perform(post("/api/v1/recovery/dlq/{dlqId}/resolve", dlqId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionNotes\":\"Manually refunded after issuer outage\",\"actor\":\"ops.lead\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"))
                .andExpect(jsonPath("$.data.resolvedAt").isNotEmpty());
    }

    @Test
    void providerOutageAndOpenCircuitBreakerDeferRetriesWithoutBurningAttempts() throws Exception {
        String providerCode = createProvider(3);

        // Trigger 3 consecutive dispatch failures to open circuit breaker
        createAndProcess(providerCode, "100.00", "FAILURE", "FAILED");
        createAndProcess(providerCode, "100.00", "FAILURE", "FAILED");
        String targetTxId = createAndProcess(providerCode, "100.00", "FAILURE", "FAILED");

        // Verify circuit breaker is OPEN in provider health endpoint
        mockMvc.perform(get("/api/v1/providers/{code}/health", providerCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.circuitBreakerState").value(CircuitBreakerState.OPEN.name()))
                .andExpect(jsonPath("$.data.consecutiveFailures").value(3));

        // Recovery must defer without burning retry attempts while circuit is OPEN
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", targetTxId)
                        .param("simulationScenario", "SUCCESS")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("DEFERRED_CIRCUIT_OPEN"))
                .andExpect(jsonPath("$.data.transactionStatus").value("FAILED"));

        assertThat(retryAttemptRepository.findByTransactionIdOrderByAttemptNumberAsc(UUID.fromString(targetTxId)))
                .isEmpty();

        // Reset circuit breaker, then simulate full provider outage (status=DISABLED)
        mockMvc.perform(post("/api/v1/recovery/circuit-breakers/{code}/reset", providerCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value(CircuitBreakerState.CLOSED.name()));

        mockMvc.perform(patch("/api/v1/providers/{code}", providerCode)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", targetTxId)
                        .param("simulationScenario", "SUCCESS")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("DEFERRED_PROVIDER_OUTAGE"));

        assertThat(retryAttemptRepository.findByTransactionIdOrderByAttemptNumberAsc(UUID.fromString(targetTxId)))
                .isEmpty();

        // Re-enable provider -> recovery now succeeds on attempt #1
        mockMvc.perform(patch("/api/v1/providers/{code}", providerCode)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", targetTxId)
                        .param("simulationScenario", "SUCCESS")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("RETRY_SUCCEEDED"))
                .andExpect(jsonPath("$.data.transactionStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.data.attemptNumber").value(1));
    }

    @Test
    void uncertainTransactionsVerifyProviderFirstAndNeverBlindlyRetry() throws Exception {
        String providerCode = createProvider(3);

        // Case A: TIMEOUT_THEN_SUCCESS -> verify resolves directly to SUCCESS with 0 retries
        String settledTxId = createAndProcess(providerCode, "900.00", "TIMEOUT_THEN_SUCCESS", "RECONCILIATION_REQUIRED");
        circuitBreaker.reset(providerCode);

        // Blindly scheduling a retry on uncertain transaction must be rejected with 409 VERIFICATION_REQUIRED
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/schedule", settledTxId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("VERIFICATION_REQUIRED"));

        // Safe recovery verifies first and settles without retrying
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", settledTxId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("VERIFIED_SUCCESS"))
                .andExpect(jsonPath("$.data.transactionStatus").value("SUCCESS"));

        assertThat(retryAttemptRepository.findByTransactionIdOrderByAttemptNumberAsc(UUID.fromString(settledTxId)))
                .isEmpty();

        // Case B: TIMEOUT_THEN_FAILURE -> verify confirms FAILED, schedules retry #1, then retry succeeds
        String failedTxId = createAndProcess(providerCode, "450.00", "TIMEOUT_THEN_FAILURE", "RECONCILIATION_REQUIRED");
        circuitBreaker.reset(providerCode);

        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", failedTxId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("VERIFIED_FAILED_RETRY_SCHEDULED"))
                .andExpect(jsonPath("$.data.transactionStatus").value("FAILED"))
                .andExpect(jsonPath("$.data.attemptNumber").value(1));

        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", failedTxId)
                        .param("simulationScenario", "SUCCESS")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("RETRY_SUCCEEDED"))
                .andExpect(jsonPath("$.data.transactionStatus").value("SUCCESS"));

        // Case C: PENDING still pending -> remains safely PENDING with 0 retries
        String pendingTxId = createAndProcess(providerCode, "220.00", "PENDING", "PENDING");
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", pendingTxId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("STILL_UNCERTAIN"))
                .andExpect(jsonPath("$.data.transactionStatus").value("PENDING"));

        assertThat(retryAttemptRepository.findByTransactionIdOrderByAttemptNumberAsc(UUID.fromString(pendingTxId)))
                .isEmpty();
    }

    @Test
    void concurrentRecoveryOperationsExecuteRetryExactlyOnce() throws Exception {
        String providerCode = createProvider(3);
        String txId = createAndProcess(providerCode, "640.00", "FAILURE", "FAILED");
        circuitBreaker.reset(providerCode);

        // Schedule attempt #1 first
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/schedule", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("RETRY_SCHEDULED"));

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", txId)
                                    .param("simulationScenario", "SUCCESS")
                                    .param("ignoreBackoffWindow", "true"))
                            .andReturn();
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int succeededCount = 0;
            int noOpCount = 0;
            for (Future<MvcResult> future : futures) {
                MvcResult res = future.get(15, TimeUnit.SECONDS);
                assertThat(res.getResponse().getStatus()).isEqualTo(200);
                JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).get("data");
                String outcome = data.get("outcome").asText();
                assertThat(data.get("transactionStatus").asText()).isEqualTo("SUCCESS");
                if ("RETRY_SUCCEEDED".equals(outcome)) {
                    succeededCount++;
                } else if ("NO_ACTION_REQUIRED".equals(outcome)) {
                    noOpCount++;
                }
            }

            assertThat(succeededCount).isEqualTo(1);
            assertThat(noOpCount).isEqualTo(threads - 1);

            UUID uuid = UUID.fromString(txId);
            assertThat(retryAttemptRepository.findByTransactionIdOrderByAttemptNumberAsc(uuid)).hasSize(1);
            // Total PAYMENT_DISPATCH records: 1 initial failure + 1 recovery success = exactly 2 (zero duplicate retries)
            long dispatchCount = providerResponseRepository.findByTransactionIdOrderByReceivedAtAsc(uuid).stream()
                    .filter(r -> r.getOperationType() == ProviderOperationType.PAYMENT_DISPATCH)
                    .count();
            assertThat(dispatchCount).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    private String createProvider(int maxRetryAttempts) {
        String code = "UPI_REC_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                code,
                "Recovery Test Rail " + code,
                ProviderStatus.ACTIVE,
                40,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                maxRetryAttempts));
        return code;
    }

    private String createAndProcess(
            String providerCode, String amount, String scenario, String expectedStatus) throws Exception {
        String createBody = """
                {
                  "amount": %s,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "rec@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(amount, providerCode);

        MvcResult created = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();
        String txId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asText();

        mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"" + scenario + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(expectedStatus));

        return txId;
    }
}
