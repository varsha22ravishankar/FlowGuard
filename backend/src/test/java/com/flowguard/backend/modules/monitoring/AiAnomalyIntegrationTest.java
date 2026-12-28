package com.flowguard.backend.modules.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import com.flowguard.backend.modules.monitoring.repository.AnomalyAlertRepository;
import com.flowguard.backend.modules.monitoring.repository.OutboxEventRepository;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

/**
 * End-to-end integration tests verifying Spring Boot <-> Python FastAPI AI anomaly integration:
 * <ul>
 *   <li>Real RestClient HTTP serialization/deserialization via {@link MockRestServiceServer}</li>
 *   <li>Real PostgreSQL/Flyway feature extraction and {@link AnomalyAlert} persistence</li>
 *   <li>Atomic {@link EventType#ANOMALY_DETECTED} + OutboxEvent recording</li>
 *   <li>Strict safety guarantee: AI NEVER mutates {@link TransactionStatus}</li>
 *   <li>Graceful degradation when the Python AI microservice is offline</li>
 * </ul>
 */
@SpringBootTest(properties = "spring.main.allow-bean-definition-overriding=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AiAnomalyIntegrationTest.MockAiServerConfig.class)
@Transactional
class AiAnomalyIntegrationTest {

    @TestConfiguration
    static class MockAiServerConfig {

        private final RestClient.Builder aiBuilder = RestClient.builder().baseUrl("http://localhost:8000");
        private final MockRestServiceServer mockServer = MockRestServiceServer.bindTo(aiBuilder).build();

        @Bean
        public MockRestServiceServer aiMockRestServiceServer() {
            return mockServer;
        }

        @Bean(name = "aiRestClient")
        @Primary
        public RestClient testAiRestClient() {
            return aiBuilder.build();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MockRestServiceServer aiMockServer;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private AnomalyAlertRepository anomalyAlertRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    private String providerCode;

    @BeforeEach
    void setUp() {
        aiMockServer.reset();
        providerCode = "AI_SIM_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                providerCode,
                "AI Test Simulated Provider",
                ProviderStatus.ACTIVE,
                220,
                new BigDecimal("0.0500"),
                new BigDecimal("0.0200"),
                3));
    }

    @Test
    void analyzeTransactionPersistsAlertAndEventWithoutMutatingTransactionStatus() throws Exception {
        // 1. Create and process a real transaction so it reaches verified SUCCESS status
        UUID txId = createAndProcessTransaction("SUCCESS");
        Transaction before = transactionRepository.findById(txId).orElseThrow();
        assertThat(before.getStatus()).isEqualTo(TransactionStatus.SUCCESS);

        // 2. Stub Python FastAPI response flagging an unusual processing delay
        aiMockServer.expect(requestTo("http://localhost:8000/api/v1/anomalies/analyze-transaction"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Correlation-Id", "cid-ai-tx-test"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.provider_code")
                        .value(providerCode))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.processing_duration_ms")
                        .isNumber())
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.retry_count")
                        .value(0))
                .andRespond(withSuccess(
                        """
                        {
                          "anomalous": true,
                          "anomaly_score": 0.9125,
                          "threshold": 0.65,
                          "severity": "CRITICAL",
                          "alert_type": "UNUSUAL_PROCESSING_DELAY",
                          "summary": "AI detected UNUSUAL_PROCESSING_DELAY (score=0.9125): Processing duration far above baseline.",
                          "explanations": [
                            {
                              "feature": "processing_duration_ms",
                              "observed_value": 12400.0,
                              "baseline_mean": 335.0,
                              "z_score": 16.4,
                              "contribution": 0.72,
                              "reason": "Processing duration (ms) (12400.00) is +16.4σ above synthetic baseline (335.00)"
                            }
                          ],
                          "model_version": "isolation-forest-v1.0-synthetic",
                          "advisory_only": true,
                          "decision_authority": "OBSERVABILITY_ONLY_DO_NOT_MUTATE_PAYMENT_STATUS",
                          "analyzed_at": "2026-12-28T07:00:00Z",
                          "subject_id": "%s",
                          "provider_code": "%s"
                        }
                        """.formatted(txId, providerCode),
                        MediaType.APPLICATION_JSON));

        // 3. Invoke backend AI analysis endpoint
        MvcResult result = mockMvc.perform(post("/api/v1/alerts/analyze/transaction/{id}", txId)
                        .header("X-Correlation-Id", "cid-ai-tx-test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiServiceAvailable").value(true))
                .andExpect(jsonPath("$.data.anomalous").value(true))
                .andExpect(jsonPath("$.data.anomalyScore").value(0.9125))
                .andExpect(jsonPath("$.data.severity").value("CRITICAL"))
                .andExpect(jsonPath("$.data.alertType").value("UNUSUAL_PROCESSING_DELAY"))
                .andExpect(jsonPath("$.data.advisoryOnly").value(true))
                .andExpect(jsonPath("$.data.transactionStatusUnchanged").value(true))
                .andExpect(jsonPath("$.data.alertCreated").value(true))
                .andExpect(jsonPath("$.data.explanations[0].feature").value("processing_duration_ms"))
                .andReturn();

        aiMockServer.verify();

        // 4. Verify AnomalyAlert persisted with structured explanations JSON metadata
        List<AnomalyAlert> alerts = anomalyAlertRepository.findByTransactionId(txId);
        assertThat(alerts).hasSize(1);
        AnomalyAlert savedAlert = alerts.get(0);
        assertThat(savedAlert.getAlertType()).isEqualTo("UNUSUAL_PROCESSING_DELAY");
        assertThat(savedAlert.getAnomalyScore()).isEqualByComparingTo("0.9125");
        JsonNode metaNode = objectMapper.readTree(savedAlert.getMetadata());
        assertThat(metaNode.get("advisoryOnly").asBoolean()).isTrue();
        assertThat(metaNode.get("explanations").isArray()).isTrue();
        assertThat(metaNode.get("explanations").get(0).get("feature").asText())
                .isEqualTo("processing_duration_ms");

        // 5. Verify ANOMALY_DETECTED event + atomic OutboxEvent recorded with fromStatus == toStatus
        List<TransactionEvent> anomalyEvents = transactionEventRepository
                .findByTransactionIdAndEventTypeOrderBySequenceNumberAsc(txId, EventType.ANOMALY_DETECTED);
        assertThat(anomalyEvents).hasSize(1);
        assertThat(anomalyEvents.get(0).getFromStatus()).isEqualTo(TransactionStatus.SUCCESS);
        assertThat(anomalyEvents.get(0).getToStatus()).isEqualTo(TransactionStatus.SUCCESS);
        assertThat(outboxEventRepository
                        .findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc("Transaction", txId))
                .anyMatch(o -> EventType.ANOMALY_DETECTED.name().equals(o.getEventType()));

        // 6. CRITICAL SAFETY CHECK: Transaction status remains strictly SUCCESS (AI never mutates payment state)
        Transaction after = transactionRepository.findById(txId).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(TransactionStatus.SUCCESS);

        String alertId = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("alertId").asText();
        assertThat(alertId).isEqualTo(savedAlert.getId().toString());
    }

    @Test
    void analyzeProviderDetectsAbnormalFailurePatternAndCreatesAlert() throws Exception {
        // Generate a failed transaction so provider has live telemetry
        createAndProcessTransaction("FAILURE");

        aiMockServer.expect(requestTo("http://localhost:8000/api/v1/anomalies/analyze-provider"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.provider_code")
                        .value(providerCode))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.failure_frequency")
                        .value(1.0))
                .andRespond(withSuccess(
                        """
                        {
                          "anomalous": true,
                          "anomaly_score": 0.8840,
                          "threshold": 0.65,
                          "severity": "HIGH",
                          "alert_type": "ABNORMAL_PROVIDER_FAILURE_PATTERN",
                          "summary": "AI detected ABNORMAL_PROVIDER_FAILURE_PATTERN for provider.",
                          "explanations": [
                            {
                              "feature": "failure_frequency",
                              "observed_value": 1.0,
                              "baseline_mean": 0.026,
                              "z_score": 45.0,
                              "contribution": 0.85,
                              "reason": "Provider failure frequency (1.00) is +45.0σ above synthetic baseline (0.03)"
                            }
                          ],
                          "model_version": "isolation-forest-v1.0-synthetic",
                          "advisory_only": true,
                          "decision_authority": "OBSERVABILITY_ONLY_DO_NOT_MUTATE_PAYMENT_STATUS",
                          "analyzed_at": "2026-12-28T07:05:00Z",
                          "subject_id": "%s",
                          "provider_code": "%s"
                        }
                        """.formatted(providerCode, providerCode),
                        MediaType.APPLICATION_JSON));

        mockMvc.perform(post("/api/v1/alerts/analyze/provider/{code}", providerCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subjectType").value("PROVIDER"))
                .andExpect(jsonPath("$.data.anomalous").value(true))
                .andExpect(jsonPath("$.data.alertType").value("ABNORMAL_PROVIDER_FAILURE_PATTERN"))
                .andExpect(jsonPath("$.data.alertCreated").value(true));

        aiMockServer.verify();

        PaymentProvider provider = paymentProviderRepository.findByCode(providerCode).orElseThrow();
        assertThat(anomalyAlertRepository.findByPaymentProviderId(provider.getId())).hasSize(1);
    }

    @Test
    void gracefulDegradationWhenAiServiceIsUnavailableNeverBreaksTransaction() throws Exception {
        UUID txId = createAndProcessTransaction("SUCCESS");

        aiMockServer.expect(requestTo("http://localhost:8000/api/v1/anomalies/analyze-transaction"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withServiceUnavailable());

        mockMvc.perform(post("/api/v1/alerts/analyze/transaction/{id}", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiServiceAvailable").value(false))
                .andExpect(jsonPath("$.data.anomalous").value(false))
                .andExpect(jsonPath("$.data.alertCreated").value(false))
                .andExpect(jsonPath("$.data.transactionStatusUnchanged").value(true))
                .andExpect(jsonPath("$.data.advisoryOnly").value(true))
                .andExpect(jsonPath("$.data.fallbackReason", containsString("503")));

        aiMockServer.verify();
        assertThat(transactionRepository.findById(txId).orElseThrow().getStatus())
                .isEqualTo(TransactionStatus.SUCCESS);
        assertThat(anomalyAlertRepository.findByTransactionId(txId)).isEmpty();
    }

    @Test
    void aiStatusEndpointReturnsModelMetricsAndDegradesGracefullyWhenOffline() throws Exception {
        aiMockServer.expect(requestTo("http://localhost:8000/api/v1/model/info"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        """
                        {
                          "service": "flowguard-ai-anomaly-service",
                          "version": "1.0.0",
                          "model_version": "isolation-forest-v1.0-synthetic",
                          "algorithm": "Scikit-learn StandardScaler + IsolationForest",
                          "transaction_features": ["processing_duration_ms", "retry_count"],
                          "provider_features": ["failure_frequency", "timeout_frequency"],
                          "advisory_only": true,
                          "transaction_metrics": {
                            "dataset_type": "synthetic_holdout_v1",
                            "training_samples": 2060,
                            "holdout_normal_samples": 500,
                            "holdout_anomaly_samples": 120,
                            "precision": 0.94,
                            "recall": 0.98,
                            "f1_score": 0.96,
                            "roc_auc": 0.995,
                            "pr_auc": 0.989,
                            "true_positives": 118,
                            "false_positives": 7,
                            "true_negatives": 493,
                            "false_negatives": 2,
                            "threshold": 0.65
                          },
                          "limitations": ["Trained on synthetic data only."]
                        }
                        """,
                        MediaType.APPLICATION_JSON));

        mockMvc.perform(get("/api/v1/alerts/ai/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(true))
                .andExpect(jsonPath("$.data.advisoryOnly").value(true))
                .andExpect(jsonPath("$.data.modelVersion").value("isolation-forest-v1.0-synthetic"))
                .andExpect(jsonPath("$.data.transactionMetrics.rocAuc").value(0.995));

        aiMockServer.verify();
        aiMockServer.reset();

        aiMockServer.expect(requestTo("http://localhost:8000/api/v1/model/info"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServiceUnavailable());

        mockMvc.perform(get("/api/v1/alerts/ai/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false))
                .andExpect(jsonPath("$.data.advisoryOnly").value(true));

        aiMockServer.verify();
    }

    private UUID createAndProcessTransaction(String scenario) throws Exception {
        MvcResult createRes = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 425.00,
                                  "currency": "USD",
                                  "providerCode": "%s",
                                  "payerIdentifier": "sim-payer-ai-01",
                                  "payeeIdentifier": "sim-payee-ai-02"
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isCreated())
                .andReturn();

        UUID txId = UUID.fromString(objectMapper.readTree(createRes.getResponse().getContentAsString())
                .path("data").path("id").asText());

        mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "simulationScenario": "%s" }
                                """.formatted(scenario)))
                .andExpect(status().isOk());

        return txId;
    }
}
