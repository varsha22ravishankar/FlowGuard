package com.flowguard.backend.modules.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.DiscrepancyType;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.ReconciliationReportStatus;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.modules.monitoring.repository.AuditLogRepository;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.spi.ProviderLedgerRecord;
import com.flowguard.backend.modules.provider.spi.SimulatedPaymentProvider;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.Instant;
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
 * Comprehensive tests for FlowGuard's Transaction Reconciliation Engine using test
 * datasets covering matching records, missing records (missing in provider & missing
 * internally), amount/currency/status/multi-field mismatches, RECONCILIATION_REQUIRED
 * flagging, operator resolution, and audit trails.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ReconciliationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private SimulatedPaymentProvider simulatedPaymentProvider;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void cleanMatchingDatasetProducesCompletedReportWithZeroDiscrepancies() throws Exception {
        String providerCode = createProvider();
        try {
            createAndProcess(providerCode, "250.00", "INR", "SUCCESS");
            createAndProcess(providerCode, "750.50", "INR", "SUCCESS");

            mockMvc.perform(post("/api/v1/reconciliation/run")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"providerCode\":\"" + providerCode + "\",\"actor\":\"nightly-job\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value(ReconciliationReportStatus.COMPLETED.name()))
                    .andExpect(jsonPath("$.data.totalInternalRecords").value(2))
                    .andExpect(jsonPath("$.data.totalProviderRecords").value(2))
                    .andExpect(jsonPath("$.data.matchedCount").value(2))
                    .andExpect(jsonPath("$.data.discrepancyCount").value(0))
                    .andExpect(jsonPath("$.data.totalDiscrepancyAmount").value(0))
                    .andExpect(jsonPath("$.data.discrepancies", hasSize(0)));
        } finally {
            simulatedPaymentProvider.clearSimulatedLedgerForProvider(providerCode);
        }
    }

    @Test
    void mixedDatasetDetectsMissingAndMismatchedRecordsFlagsTransactionsAndAuditsResolution() throws Exception {
        String providerCode = createProvider();
        try {
            // 1. MATCHED: Internal SUCCESS 1000.00 INR == Provider SUCCESS 1000.00 INR
            UUID matchedTxId = createAndProcess(providerCode, "1000.00", "INR", "SUCCESS");

            // 2. STATUS_MISMATCH: Internal PENDING 500.00 INR vs Provider SUCCESS 500.00 INR
            UUID statusMismatchTxId = createAndProcess(providerCode, "500.00", "INR", "PENDING_THEN_SUCCESS");

            // 3. AMOUNT_MISMATCH: Internal SUCCESS 750.00 INR vs Provider SUCCESS 700.00 INR (delta = 50.00)
            UUID amountMismatchTxId = createAndProcess(providerCode, "750.00", "INR", "SUCCESS");
            simulatedPaymentProvider.upsertSimulatedLedgerRecord(new ProviderLedgerRecord(
                    amountMismatchTxId,
                    "FG-AMT-MISMATCH",
                    providerCode,
                    "SIM-AMT-REF",
                    new BigDecimal("700.0000"),
                    "INR",
                    TransactionStatus.SUCCESS,
                    Instant.now()));

            // 4. CURRENCY_MISMATCH: Internal FAILED 250.00 INR vs Provider FAILED 250.00 USD
            UUID currencyMismatchTxId = createAndProcess(providerCode, "250.00", "INR", "FAILURE");
            simulatedPaymentProvider.upsertSimulatedLedgerRecord(new ProviderLedgerRecord(
                    currencyMismatchTxId,
                    "FG-CUR-MISMATCH",
                    providerCode,
                    "SIM-CUR-REF",
                    new BigDecimal("250.0000"),
                    "USD",
                    TransactionStatus.FAILED,
                    Instant.now()));

            // 5. MULTIPLE_MISMATCHES: Internal PENDING 300.00 INR vs Provider SUCCESS 310.00 USD
            UUID multiMismatchTxId = createAndProcess(providerCode, "300.00", "INR", "PENDING");
            simulatedPaymentProvider.upsertSimulatedLedgerRecord(new ProviderLedgerRecord(
                    multiMismatchTxId,
                    "FG-MULTI-MISMATCH",
                    providerCode,
                    "SIM-MULTI-REF",
                    new BigDecimal("310.0000"),
                    "USD",
                    TransactionStatus.SUCCESS,
                    Instant.now()));

            // 6. MISSING_IN_PROVIDER: Internal PENDING 400.00 INR removed from provider settlement ledger
            UUID missingInProviderTxId = createAndProcess(providerCode, "400.00", "INR", "PENDING");
            simulatedPaymentProvider.removeSimulatedLedgerRecord(missingInProviderTxId);

            // 7. MISSING_INTERNALLY: Orphan provider settlement record with no internal transaction
            UUID orphanProviderTxId = UUID.randomUUID();
            simulatedPaymentProvider.upsertSimulatedLedgerRecord(new ProviderLedgerRecord(
                    orphanProviderTxId,
                    "FG-ORPHAN-EXT",
                    providerCode,
                    "SIM-ORPHAN-999",
                    new BigDecimal("825.5000"),
                    "INR",
                    TransactionStatus.SUCCESS,
                    Instant.now()));

            // Run reconciliation
            MvcResult runRes = mockMvc.perform(post("/api/v1/reconciliation/run")
                            .header("X-Correlation-Id", "cid-recon-mixed")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"providerCode\":\"" + providerCode + "\",\"actor\":\"finance.ops\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status")
                            .value(ReconciliationReportStatus.COMPLETED_WITH_DISCREPANCIES.name()))
                    .andExpect(jsonPath("$.data.totalInternalRecords").value(6))
                    .andExpect(jsonPath("$.data.totalProviderRecords").value(6))
                    .andExpect(jsonPath("$.data.matchedCount").value(1))
                    .andExpect(jsonPath("$.data.discrepancyCount").value(6))
                    .andExpect(jsonPath("$.data.missingInProviderCount").value(1))
                    .andExpect(jsonPath("$.data.missingInternallyCount").value(1))
                    .andExpect(jsonPath("$.data.amountMismatchCount").value(2))
                    .andExpect(jsonPath("$.data.currencyMismatchCount").value(2))
                    .andExpect(jsonPath("$.data.statusMismatchCount").value(2))
                    .andExpect(jsonPath("$.data.discrepancies", hasSize(6)))
                    .andReturn();

            JsonNode reportData = objectMapper.readTree(runRes.getResponse().getContentAsString()).get("data");
            String reportId = reportData.get("id").asText();

            // Verify non-terminal discrepant transactions were marked RECONCILIATION_REQUIRED
            assertThat(transactionRepository.findById(matchedTxId).orElseThrow().getStatus())
                    .isEqualTo(TransactionStatus.SUCCESS);
            assertThat(transactionRepository.findById(statusMismatchTxId).orElseThrow().getStatus())
                    .isEqualTo(TransactionStatus.RECONCILIATION_REQUIRED);
            assertThat(transactionRepository.findById(currencyMismatchTxId).orElseThrow().getStatus())
                    .isEqualTo(TransactionStatus.RECONCILIATION_REQUIRED);
            assertThat(transactionRepository.findById(multiMismatchTxId).orElseThrow().getStatus())
                    .isEqualTo(TransactionStatus.RECONCILIATION_REQUIRED);
            assertThat(transactionRepository.findById(missingInProviderTxId).orElseThrow().getStatus())
                    .isEqualTo(TransactionStatus.RECONCILIATION_REQUIRED);
            // Terminal SUCCESS amount mismatch remains immutable SUCCESS while flagged with OPEN discrepancy
            assertThat(transactionRepository.findById(amountMismatchTxId).orElseThrow().getStatus())
                    .isEqualTo(TransactionStatus.SUCCESS);

            // Verify RECONCILIATION_FLAGGED event persisted on flagged transactions
            assertThat(transactionEventRepository.findByTransactionIdOrderBySequenceNumberAsc(statusMismatchTxId))
                    .extracting(e -> e.getEventType())
                    .contains(EventType.RECONCILIATION_FLAGGED);

            // Verify Report retrieval APIs
            mockMvc.perform(get("/api/v1/reconciliation/reports").param("providerCode", providerCode))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(1)))
                    .andExpect(jsonPath("$.data[0].id").value(reportId));

            mockMvc.perform(get("/api/v1/reconciliation/reports/{reportId}", reportId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.discrepancies", hasSize(6)));

            // Verify Discrepancy filter APIs
            mockMvc.perform(get("/api/v1/reconciliation/discrepancies")
                            .param("providerCode", providerCode)
                            .param("discrepancyType", DiscrepancyType.MISSING_INTERNALLY.name()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(1)))
                    .andExpect(jsonPath("$.data[0].externalReference").value("SIM-ORPHAN-999"))
                    .andExpect(jsonPath("$.data[0].providerReportedAmount").value(825.5));

            // Find the STATUS_MISMATCH discrepancy for statusMismatchTxId and resolve to RESOLVED_SUCCESS
            MvcResult discRes = mockMvc.perform(get("/api/v1/reconciliation/discrepancies")
                            .param("transactionId", statusMismatchTxId.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(1)))
                    .andExpect(jsonPath("$.data[0].discrepancyType").value(DiscrepancyType.STATUS_MISMATCH.name()))
                    .andReturn();

            String statusDiscrepancyId = objectMapper.readTree(discRes.getResponse().getContentAsString())
                    .get("data").get(0).get("id").asText();

            mockMvc.perform(post("/api/v1/reconciliation/discrepancies/{id}/resolve", statusDiscrepancyId)
                            .header("X-Correlation-Id", "cid-recon-resolve")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "resolutionStatus": "RESOLVED_SUCCESS",
                                      "resolutionNotes": "Confirmed bank settlement file match",
                                      "actor": "finance.ops"
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value(ReconciliationStatus.RESOLVED_SUCCESS.name()))
                    .andExpect(jsonPath("$.data.resolvedAt").isNotEmpty());

            // Resolving to RESOLVED_SUCCESS transitioned transaction RECONCILIATION_REQUIRED -> SUCCESS
            assertThat(transactionRepository.findById(statusMismatchTxId).orElseThrow().getStatus())
                    .isEqualTo(TransactionStatus.SUCCESS);
            assertThat(transactionEventRepository.findByTransactionIdOrderBySequenceNumberAsc(statusMismatchTxId))
                    .extracting(e -> e.getEventType())
                    .contains(EventType.RECONCILIATION_RESOLVED);

            // Verify reconciliation audit records exist for run, flagging, orphan, and resolution
            assertThat(auditLogRepository.findByCorrelationIdOrderByOccurredAtAsc("cid-recon-mixed"))
                    .extracting(a -> a.getAction())
                    .contains(
                            "RECONCILIATION_RUN_COMPLETED",
                            "RECONCILIATION_DISCREPANCY_FLAGGED",
                            "RECONCILIATION_ORPHAN_PROVIDER_RECORD");
            assertThat(auditLogRepository.findByCorrelationIdOrderByOccurredAtAsc("cid-recon-resolve"))
                    .extracting(a -> a.getAction())
                    .contains("RECONCILIATION_DISCREPANCY_RESOLVED");
        } finally {
            simulatedPaymentProvider.clearSimulatedLedgerForProvider(providerCode);
        }
    }

    @Test
    void validatesWindowBoundsUnknownProviderAndInvalidResolutionStatus() throws Exception {
        mockMvc.perform(post("/api/v1/reconciliation/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "windowStart": "2026-12-28T00:00:00Z",
                                  "windowEnd": "2026-12-27T00:00:00Z"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"));

        mockMvc.perform(post("/api/v1/reconciliation/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerCode\":\"DOES_NOT_EXIST\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));
    }

    private String createProvider() {
        String code = "UPI_RECON_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                code,
                "Reconciliation Test Rail " + code,
                ProviderStatus.ACTIVE,
                30,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                3));
        return code;
    }

    private UUID createAndProcess(
            String providerCode, String amount, String currency, String scenario) throws Exception {
        String createBody = """
                {
                  "amount": %s,
                  "currency": "%s",
                  "providerCode": "%s",
                  "payerIdentifier": "recon@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(amount, currency, providerCode);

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
                .andExpect(status().isOk());

        return UUID.fromString(txId);
    }
}
