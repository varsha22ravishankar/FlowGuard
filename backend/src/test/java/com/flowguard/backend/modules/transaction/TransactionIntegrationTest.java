package com.flowguard.backend.modules.transaction;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import java.math.BigDecimal;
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
 * Full-stack integration test exercising REST controller, service, specifications,
 * JPA repositories, and Flyway V1+V2 migrations end to end.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TransactionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Test
    void fullTransactionLifecycleCreationFilteringPaginationAndInvalidTransitionRejection() throws Exception {
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                "UPI_INT_RAIL",
                "Integration Test UPI Rail",
                ProviderStatus.ACTIVE,
                90,
                new BigDecimal("0.0100"),
                new BigDecimal("0.0050"),
                3));

        String createPayload = """
                {
                  "amount": 1999.75,
                  "currency": "INR",
                  "providerCode": "UPI_INT_RAIL",
                  "payerIdentifier": "user1@flowsim",
                  "payeeIdentifier": "store1@flowsim",
                  "metadata": {
                    "orderId": "ORD-INT-99",
                    "tier": "PRIORITY"
                  }
                }
                """;

        MvcResult createResult = mockMvc.perform(post("/api/v1/transactions")
                        .header("X-Correlation-Id", "cid-int-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.metadata.orderId").value("ORD-INT-99"))
                .andReturn();

        JsonNode createdData = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("data");
        String txId = createdData.get("id").asText();
        String refCode = createdData.get("referenceCode").asText();

        mockMvc.perform(get("/api/v1/transactions/{id}", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.referenceCode").value(refCode))
                .andExpect(jsonPath("$.data.providerCode").value("UPI_INT_RAIL"));

        mockMvc.perform(get("/api/v1/transactions/reference/{ref}", refCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(txId));

        // Valid transitions: CREATED -> PROCESSING -> PENDING -> RECONCILIATION_REQUIRED -> SUCCESS
        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"PROCESSING\",\"actor\":\"dispatcher\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"PENDING\",\"actor\":\"provider-gateway\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"RECONCILIATION_REQUIRED\",\"actor\":\"reconciler\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECONCILIATION_REQUIRED"));

        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"SUCCESS\",\"providerTransactionRef\":\"BANK-7788\",\"actor\":\"reconciler\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.providerTransactionRef").value("BANK-7788"))
                .andExpect(jsonPath("$.data.completedAt").isNotEmpty());

        // Invalid transition from terminal SUCCESS -> FAILED must be rejected with 409
        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"FAILED\",\"failureReason\":\"Illegal reversal\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_STATE_TRANSITION"));

        // Event timeline should record 1 creation + 4 valid transitions = 5 events
        mockMvc.perform(get("/api/v1/transactions/{id}/events", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(5)))
                .andExpect(jsonPath("$.data[0].eventType").value("TRANSACTION_CREATED"))
                .andExpect(jsonPath("$.data[4].toStatus").value("SUCCESS"));

        // Filtered pagination query
        mockMvc.perform(get("/api/v1/transactions")
                        .param("status", "SUCCESS")
                        .param("providerCode", "UPI_INT_RAIL")
                        .param("currency", "INR")
                        .param("minAmount", "1500.00")
                        .param("maxAmount", "2500.00")
                        .param("page", "0")
                        .param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(txId));
    }
}
