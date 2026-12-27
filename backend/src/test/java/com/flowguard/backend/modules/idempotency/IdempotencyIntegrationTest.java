package com.flowguard.backend.modules.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.repository.ProviderResponseRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Full-stack integration & multi-threaded concurrency tests for database-backed
 * idempotency. Runs without a class-level {@code @Transactional} wrapper so worker
 * threads contend directly against committed rows and the database UNIQUE constraint
 * {@code uq_idempotency_records_key}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IdempotencyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private ProviderResponseRepository providerResponseRepository;

    private String providerCode;

    @BeforeEach
    void ensureProvider() {
        providerCode = "UPI_IDEM_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                providerCode,
                "Idempotency Test Rail",
                ProviderStatus.ACTIVE,
                40,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                3));
    }

    @Test
    void repeatedIdenticalCreateReturnsOriginalResultWithoutDuplicateTransactions() throws Exception {
        String key = "idem-create-repeat-" + UUID.randomUUID();
        String body1 = """
                {
                  "amount": 1250.50,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "alice@flowsim",
                  "payeeIdentifier": "merchant@flowsim",
                  "metadata": { "b": 2, "a": "first" }
                }
                """.formatted(providerCode);

        // Semantically identical payload with normalized decimal scale and reordered metadata keys
        String body2 = """
                {
                  "amount": 1250.5,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "alice@flowsim",
                  "payeeIdentifier": "merchant@flowsim",
                  "metadata": { "a": "first", "b": 2 }
                }
                """.formatted(providerCode);

        MvcResult first = mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body1))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Key", key))
                .andExpect(header().string("Idempotency-Replayed", "false"))
                .andReturn();

        MvcResult second = mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body2))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Key", key))
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andReturn();

        JsonNode data1 = objectMapper.readTree(first.getResponse().getContentAsString()).get("data");
        JsonNode data2 = objectMapper.readTree(second.getResponse().getContentAsString()).get("data");

        assertThat(data2.get("id").asText()).isEqualTo(data1.get("id").asText());
        assertThat(data2.get("referenceCode").asText()).isEqualTo(data1.get("referenceCode").asText());

        UUID txId = UUID.fromString(data1.get("id").asText());
        assertThat(transactionRepository.findByIdempotencyKey(key)).isPresent();
        assertThat(transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(txId))
                .extracting(e -> e.getEventType())
                .contains(EventType.TRANSACTION_CREATED, EventType.IDEMPOTENCY_REPLAYED);

        // Verify inspection endpoint shows persisted request & association
        mockMvc.perform(get("/api/v1/idempotency/{key}", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.transactionId").value(txId.toString()))
                .andExpect(jsonPath("$.data.requestHash").isNotEmpty())
                .andExpect(jsonPath("$.data.requestPayload").isNotEmpty());
    }

    @Test
    void reusingKeyWithDifferentPayloadIsRejectedWith409Conflict() throws Exception {
        String key = "idem-conflict-" + UUID.randomUUID();
        String originalBody = """
                {
                  "amount": 500.00,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "alice@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(providerCode);

        String mutatedBody = """
                {
                  "amount": 999.00,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "alice@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(providerCode);

        MvcResult created = mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(originalBody))
                .andExpect(status().isCreated())
                .andReturn();

        UUID txId = UUID.fromString(
                objectMapper.readTree(created.getResponse().getContentAsString()).get("data").get("id").asText());

        mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mutatedBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        assertThat(transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(txId))
                .extracting(e -> e.getEventType())
                .contains(EventType.IDEMPOTENCY_CONFLICT);
    }

    @Test
    void repeatedProcessCallsWithSameKeyPreventDuplicateProviderProcessing() throws Exception {
        String createKey = "idem-proc-create-" + UUID.randomUUID();
        String processKey = "idem-proc-exec-" + UUID.randomUUID();

        String createBody = """
                {
                  "amount": 880.00,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "alice@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(providerCode);

        MvcResult created = mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", createKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();
        String txId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asText();

        String processBody = "{\"simulationScenario\":\"SUCCESS\"}";

        MvcResult firstProcess = mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                        .header("Idempotency-Key", processKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(processBody))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "false"))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andReturn();

        String originalProviderRef = objectMapper.readTree(firstProcess.getResponse().getContentAsString())
                .get("data").get("providerTransactionRef").asText();

        // Repeat twice: must replay exact original result without calling provider again
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                            .header("Idempotency-Key", processKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(processBody))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Idempotency-Replayed", "true"))
                    .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                    .andExpect(jsonPath("$.data.providerTransactionRef").value(originalProviderRef));
        }

        // Provider must have been called EXACTLY ONCE
        assertThat(providerResponseRepository.findByTransactionIdOrderByReceivedAtAsc(UUID.fromString(txId)))
                .hasSize(1);
    }

    @Test
    void concurrentDuplicateCreateRequestsProduceExactlyOneTransaction() throws Exception {
        int threads = 8;
        String key = "idem-concurrent-create-" + UUID.randomUUID();
        String correlationId = "cid-conc-" + UUID.randomUUID().toString().substring(0, 8);
        String body = """
                {
                  "amount": 420.00,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "race@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(providerCode);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/api/v1/transactions")
                                    .header("Idempotency-Key", key)
                                    .header("X-Correlation-Id", correlationId)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn();
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            Set<String> returnedIds = new HashSet<>();
            Set<String> returnedRefs = new HashSet<>();
            int freshCount = 0;
            int replayedCount = 0;

            for (Future<MvcResult> future : futures) {
                MvcResult res = future.get(15, TimeUnit.SECONDS);
                assertThat(res.getResponse().getStatus()).isEqualTo(201);
                JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).get("data");
                returnedIds.add(data.get("id").asText());
                returnedRefs.add(data.get("referenceCode").asText());
                if ("true".equals(res.getResponse().getHeader("Idempotency-Replayed"))) {
                    replayedCount++;
                } else {
                    freshCount++;
                }
            }

            assertThat(returnedIds).hasSize(1);
            assertThat(returnedRefs).hasSize(1);
            assertThat(freshCount).isEqualTo(1);
            assertThat(replayedCount).isEqualTo(threads - 1);
            assertThat(transactionRepository.findByCorrelationId(correlationId)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentDuplicateProcessRequestsInvokeProviderExactlyOnce() throws Exception {
        String createBody = """
                {
                  "amount": 950.00,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "raceproc@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(providerCode);

        MvcResult created = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();
        String txId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("data").get("id").asText();

        int threads = 6;
        String processKey = "idem-concurrent-proc-" + UUID.randomUUID();
        String processBody = "{\"simulationScenario\":\"SUCCESS\"}";

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                                    .header("Idempotency-Key", processKey)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(processBody))
                            .andReturn();
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            Set<String> providerRefs = new HashSet<>();
            int freshCount = 0;
            int replayedCount = 0;

            for (Future<MvcResult> future : futures) {
                MvcResult res = future.get(15, TimeUnit.SECONDS);
                assertThat(res.getResponse().getStatus()).isEqualTo(200);
                JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).get("data");
                assertThat(data.get("status").asText()).isEqualTo("SUCCESS");
                providerRefs.add(data.get("providerTransactionRef").asText());
                if ("true".equals(res.getResponse().getHeader("Idempotency-Replayed"))) {
                    replayedCount++;
                } else {
                    freshCount++;
                }
            }

            assertThat(providerRefs).hasSize(1);
            assertThat(freshCount).isEqualTo(1);
            assertThat(replayedCount).isEqualTo(threads - 1);
            assertThat(providerResponseRepository.findByTransactionIdOrderByReceivedAtAsc(UUID.fromString(txId)))
                    .hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
