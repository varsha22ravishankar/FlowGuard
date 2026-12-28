package com.flowguard.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.spi.ProviderLedgerRecord;
import com.flowguard.backend.modules.provider.spi.SimulatedPaymentProvider;
import com.flowguard.backend.modules.reconciliation.repository.ReconciliationRecordRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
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
 * Capstone end-to-end demonstration scenario verifying every FlowGuard reliability pillar
 * and every REST contract consumed by the React operations console:
 * <ol>
 *   <li>Transaction lifecycle + Idempotency-Key duplicate replay & conflict rejection</li>
 *   <li>Timeout safe handling (never blindly retry) -> provider verification -> SUCCESS</li>
 *   <li>Controlled failure retry -> exhaustion -> Dead Letter Queue capture</li>
 *   <li>Reconciliation discrepancy detection (amount mismatch & missing record)</li>
 *   <li>Frontend-backend REST API contract parity across all console pages</li>
 * </ol>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EndToEndPlatformScenarioTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private SimulatedPaymentProvider simulatedPaymentProvider;

    @Autowired
    private ReconciliationRecordRepository reconciliationRecordRepository;

    private String providerCode;

    @AfterEach
    void tearDown() {
        simulatedPaymentProvider.clearSimulatedLedgerForProvider(providerCode);
        reconciliationRecordRepository.deleteAll(reconciliationRecordRepository.findAll().stream()
                .filter(r -> providerCode.equals(r.getProviderCode()))
                .toList());
    }

    @BeforeEach
    void setUp() {
        providerCode = "DEMO_UPI_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                providerCode,
                "FlowGuard Demo Simulated UPI",
                ProviderStatus.ACTIVE,
                120,
                new BigDecimal("0.0000"),
                new BigDecimal("0.0000"),
                2));
    }

    @Test
    void fullDemonstrationWorkflowAndFrontendBackendContractParity() throws Exception {
        // ------------------------------------------------------------------
        // 1. Idempotent creation + duplicate replay + conflict rejection
        // ------------------------------------------------------------------
        String idemKey = "demo-idem-" + UUID.randomUUID();
        String createBody = """
                {
                  "amount": 1250.00,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "demo.payer@simupi",
                  "payeeIdentifier": "demo.merchant@simupi",
                  "metadata": { "scenario": "capstone-demo" }
                }
                """.formatted(providerCode);

        MvcResult firstCreate = mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andReturn();

        String tx1Id = extractId(firstCreate);

        // Exact replay returns identical transaction ID with Idempotency-Replayed: true
        mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.data.id").value(tx1Id));

        // Same key with mutated amount -> 409 Conflict
        mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody.replace("1250.00", "9999.00")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Process tx1 to verified SUCCESS
        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx1Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "simulationScenario": "SUCCESS" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));

        // ------------------------------------------------------------------
        // 2. Timeout -> RECONCILIATION_REQUIRED -> Safe Verification -> SUCCESS
        // ------------------------------------------------------------------
        String tx2Id = createTransaction(750.00, "USD");
        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx2Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "simulationScenario": "TIMEOUT_THEN_SUCCESS" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"));

        // Blind retry scheduling must be rejected for uncertain state
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/schedule", tx2Id))
                .andExpect(status().isConflict());

        // Safe recovery verifies authoritative provider outcome and closes without duplicate debit
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", tx2Id)
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("VERIFIED_SUCCESS"))
                .andExpect(jsonPath("$.data.transactionStatus").value("SUCCESS"));

        // ------------------------------------------------------------------
        // 3. Failure -> Controlled Retries -> Dead Letter Queue
        // ------------------------------------------------------------------
        String tx3Id = createTransaction(300.00, "USD");
        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx3Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "simulationScenario": "FAILURE" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"));

        // Exhaust maxRetryAttempts = 2 -> routes to Dead Letter Queue
        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", tx3Id)
                        .param("simulationScenario", "FAILURE")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("RETRY_FAILED_RESCHEDULED"));

        mockMvc.perform(post("/api/v1/recovery/transactions/{id}/recover", tx3Id)
                        .param("simulationScenario", "FAILURE")
                        .param("ignoreBackoffWindow", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("DEAD_LETTERED"))
                .andExpect(jsonPath("$.data.deadLetterId").isNotEmpty());

        // ------------------------------------------------------------------
        // 4. Reconciliation detects external ledger mismatch & flags RECONCILIATION_REQUIRED
        // ------------------------------------------------------------------
        String tx4Id = createTransaction(500.00, "USD");
        MvcResult tx4Proc = mockMvc.perform(post("/api/v1/transactions/{id}/process", tx4Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "simulationScenario": "PENDING" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn();
        String tx4Ref = objectMapper.readTree(tx4Proc.getResponse().getContentAsString())
                .path("data").path("referenceCode").asText();
        String tx4ProviderRef = objectMapper.readTree(tx4Proc.getResponse().getContentAsString())
                .path("data").path("providerTransactionRef").asText();

        // Inject an amount discrepancy in simulated provider ledger (500.00 internal vs 480.00 provider)
        simulatedPaymentProvider.upsertSimulatedLedgerRecord(new ProviderLedgerRecord(
                UUID.fromString(tx4Id),
                tx4Ref,
                providerCode,
                tx4ProviderRef,
                new BigDecimal("480.0000"),
                "USD",
                com.flowguard.backend.common.enums.TransactionStatus.PENDING,
                Instant.now()));

        mockMvc.perform(post("/api/v1/reconciliation/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "providerCode": "%s", "actor": "DEMO_RUNNER" }
                                """.formatted(providerCode)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED_WITH_DISCREPANCIES"))
                .andExpect(jsonPath("$.data.amountMismatchCount", greaterThanOrEqualTo(1)));

        // Discrepant transaction must now be flagged RECONCILIATION_REQUIRED
        mockMvc.perform(get("/api/v1/transactions/{id}", tx4Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"));

        // ------------------------------------------------------------------
        // 5. Verify Frontend-Backend API Contract Parity (all console views)
        // ------------------------------------------------------------------
        mockMvc.perform(get("/api/v1/monitoring/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalTransactions", greaterThanOrEqualTo(4)))
                .andExpect(jsonPath("$.data.openDiscrepancies", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.openDeadLetterCount", greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/v1/transactions/{id}/history", tx2Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.events").isArray())
                .andExpect(jsonPath("$.data.providerResponses").isArray());

        mockMvc.perform(get("/api/v1/providers/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(get("/api/v1/recovery/eligible"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.openDeadLetterCount", greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/v1/reconciliation/reports"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(get("/api/v1/alerts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(get("/api/v1/audit-logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray());

        mockMvc.perform(get("/api/v1/messaging/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.topics").isArray());

        assertThat(tx1Id).isNotEqualTo(tx2Id);
    }

    private String createTransaction(double amount, String currency) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": %s,
                                  "currency": "%s",
                                  "providerCode": "%s",
                                  "payerIdentifier": "demo.payer@simupi",
                                  "payeeIdentifier": "demo.payee@simupi"
                                }
                                """.formatted(amount, currency, providerCode)))
                .andExpect(status().isCreated())
                .andReturn();
        return extractId(res);
    }

    private String extractId(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("id").asText();
    }
}
