package com.flowguard.backend.modules.provider;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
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
 * Full-stack integration test for simulated payment provider configuration, controlled
 * failure/timeout/pending simulation, request/response recording, safe post-timeout
 * verification before retrying, and live provider health telemetry.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ProviderIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void providerConfigurationTimeoutVerificationSafetyAndHealthTelemetryEndToEnd() throws Exception {
        // 1. Register a simulated provider via REST API
        String createProviderBody = """
                {
                  "code": "UPI_SIM_E2E",
                  "name": "Simulated UPI E2E Rail",
                  "status": "ACTIVE",
                  "baseLatencyMs": 120,
                  "failureRate": 0.0500,
                  "timeoutRate": 0.0200,
                  "maxRetryAttempts": 3
                }
                """;
        mockMvc.perform(post("/api/v1/providers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createProviderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("UPI_SIM_E2E"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        // Reject invalid failureRate + timeoutRate > 1.0
        mockMvc.perform(patch("/api/v1/providers/UPI_SIM_E2E")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"failureRate\":0.7000,\"timeoutRate\":0.5000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"));

        // 2. TIMEOUT_THEN_SUCCESS: timeout must move to RECONCILIATION_REQUIRED, block blind retry, then verify to SUCCESS
        String tx1Id = createTransaction("UPI_SIM_E2E", "1500.00");

        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx1Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"TIMEOUT_THEN_SUCCESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"));

        // Blind retry must be rejected with 409 VERIFICATION_REQUIRED
        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx1Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"SUCCESS\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("VERIFICATION_REQUIRED"));

        // Verify with provider -> confirms payment actually settled on provider -> SUCCESS (no double charge!)
        mockMvc.perform(post("/api/v1/transactions/{id}/verify", tx1Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.providerTransactionRef").isNotEmpty())
                .andExpect(jsonPath("$.data.completedAt").isNotEmpty());

        // Confirm both outbound request & inbound response were recorded for dispatch AND status verification
        mockMvc.perform(get("/api/v1/transactions/{id}/provider-responses", tx1Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].operationType").value("PAYMENT_DISPATCH"))
                .andExpect(jsonPath("$.data[0].outcome").value("TIMEOUT"))
                .andExpect(jsonPath("$.data[0].requestPayload", containsString("PAYMENT_DISPATCH")))
                .andExpect(jsonPath("$.data[0].rawPayload", containsString("SIM_GATEWAY_TIMEOUT")))
                .andExpect(jsonPath("$.data[1].operationType").value("STATUS_VERIFICATION"))
                .andExpect(jsonPath("$.data[1].outcome").value("SUCCESS"))
                .andExpect(jsonPath("$.data[1].requestPayload", containsString("STATUS_VERIFICATION")));

        // 3. TIMEOUT_THEN_FAILURE -> verify confirms FAILED -> safe retry now succeeds with retryCount=1
        String tx2Id = createTransaction("UPI_SIM_E2E", "750.25");

        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx2Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"TIMEOUT_THEN_FAILURE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"));

        mockMvc.perform(post("/api/v1/transactions/{id}/verify", tx2Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failureReason").isNotEmpty());

        // Now that failure is verified, retry dispatch is safely permitted
        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx2Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"SUCCESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.retryCount").value(1));

        // 4. PENDING stays safely PENDING when verification still returns PENDING
        String tx3Id = createTransaction("UPI_SIM_E2E", "320.00");

        mockMvc.perform(post("/api/v1/transactions/{id}/process", tx3Id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulationScenario\":\"PENDING\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        mockMvc.perform(post("/api/v1/transactions/{id}/verify", tx3Id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        // 5. Provider health telemetry reflects all recorded interactions accurately
        // Recorded calls for UPI_SIM_E2E:
        // tx1: TIMEOUT, SUCCESS | tx2: TIMEOUT, FAILURE, SUCCESS | tx3: PENDING, PENDING -> total 7
        mockMvc.perform(get("/api/v1/providers/UPI_SIM_E2E/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("UPI_SIM_E2E"))
                .andExpect(jsonPath("$.data.operationalStatus").value("UP"))
                .andExpect(jsonPath("$.data.simulated").value(true))
                .andExpect(jsonPath("$.data.totalRequests").value(7))
                .andExpect(jsonPath("$.data.successCount").value(2))
                .andExpect(jsonPath("$.data.failureCount").value(1))
                .andExpect(jsonPath("$.data.timeoutCount").value(2))
                .andExpect(jsonPath("$.data.pendingCount").value(2))
                .andExpect(jsonPath("$.data.averageLatencyMs").isNumber());

        // 6. Updating provider to DEGRADED reflects immediately in health probe
        mockMvc.perform(patch("/api/v1/providers/UPI_SIM_E2E")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DEGRADED\",\"timeoutRate\":0.3000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DEGRADED"));

        mockMvc.perform(get("/api/v1/providers/UPI_SIM_E2E/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operationalStatus").value("DEGRADED"));
    }

    private String createTransaction(String providerCode, String amount) throws Exception {
        String body = """
                {
                  "amount": %s,
                  "currency": "INR",
                  "providerCode": "%s",
                  "payerIdentifier": "payer@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """.formatted(amount, providerCode);

        MvcResult result = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("data")
                .get("id")
                .asText();
    }
}
