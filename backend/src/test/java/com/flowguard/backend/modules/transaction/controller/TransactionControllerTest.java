package com.flowguard.backend.modules.transaction.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.GlobalExceptionHandler;
import com.flowguard.backend.common.exception.IdempotencyConflictException;
import com.flowguard.backend.common.exception.InvalidStateTransitionException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.config.ClockConfig;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.idempotency.service.IdempotencyExecutionResult;
import com.flowguard.backend.modules.idempotency.service.IdempotencyService;
import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import com.flowguard.backend.modules.transaction.service.TransactionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = TransactionController.class)
@Import({ClockConfig.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
class TransactionControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TransactionService transactionService;

    @MockitoBean
    private IdempotencyService idempotencyService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUpIdempotencyPassThrough() {
        when(idempotencyService.execute(any(), any(), any(), any(Integer.class), any(), any(), any()))
                .thenAnswer(invocation -> {
                    String key = invocation.getArgument(0);
                    int status = invocation.getArgument(3);
                    Supplier<Object> action = invocation.getArgument(6);
                    return IdempotencyExecutionResult.fresh(action.get(), status, key);
                });
    }

    @Test
    void createTransactionReturns201WithEnvelopeAndCorrelationId() throws Exception {
        UUID txId = UUID.randomUUID();
        TransactionResponse stub = sampleResponse(txId, TransactionStatus.CREATED);
        when(transactionService.createTransaction(any(), eq("idem-ctrl-001"))).thenReturn(stub);

        String body = """
                {
                  "amount": 1250.50,
                  "currency": "INR",
                  "providerCode": "UPI_SIM_PRIMARY",
                  "payerIdentifier": "alice@flowsim",
                  "payeeIdentifier": "merchant@flowsim",
                  "metadata": {
                    "invoice": "INV-42"
                  }
                }
                """;

        mockMvc.perform(post("/api/v1/transactions")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-create-001")
                        .header("Idempotency-Key", "idem-ctrl-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-create-001"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.correlationId").value("req-create-001"))
                .andExpect(jsonPath("$.data.id").value(txId.toString()))
                .andExpect(jsonPath("$.data.referenceCode").value("FG-TXN-20261227-CTRL001"))
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.metadata.invoice").value("INV-42"));
    }

    @Test
    void createTransactionReturns400WithFieldErrorsOnValidationFailure() throws Exception {
        String invalidBody = """
                {
                  "amount": -10.00,
                  "currency": "in",
                  "providerCode": "",
                  "payerIdentifier": "",
                  "payeeIdentifier": ""
                }
                """;

        mockMvc.perform(post("/api/v1/transactions")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-val-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.correlationId").value("req-val-001"))
                .andExpect(jsonPath("$.fieldErrors.length()").value(5));
    }

    @Test
    void transitionStatusReturns409OnInvalidStateTransition() throws Exception {
        UUID txId = UUID.randomUUID();
        when(transactionService.transitionStatus(eq(txId), any()))
                .thenThrow(new InvalidStateTransitionException(TransactionStatus.SUCCESS, TransactionStatus.FAILED));

        String body = """
                {
                  "targetStatus": "FAILED",
                  "failureReason": "Attempt to mutate terminal state"
                }
                """;

        mockMvc.perform(patch("/api/v1/transactions/{id}/status", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void getTransactionByIdReturns200And404And400ForMalformedUuid() throws Exception {
        UUID txId = UUID.randomUUID();
        when(transactionService.getTransactionById(txId))
                .thenReturn(sampleResponse(txId, TransactionStatus.PROCESSING));

        mockMvc.perform(get("/api/v1/transactions/{id}", txId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(txId.toString()))
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        UUID missingId = UUID.randomUUID();
        when(transactionService.getTransactionById(missingId))
                .thenThrow(new ResourceNotFoundException("Transaction", missingId));

        mockMvc.perform(get("/api/v1/transactions/{id}", missingId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/transactions/not-a-valid-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));
    }

    @Test
    void listTransactionsReturnsPaginatedResponse() throws Exception {
        UUID txId = UUID.randomUUID();
        PagedResponse<TransactionResponse> page = new PagedResponse<>(
                List.of(sampleResponse(txId, TransactionStatus.CREATED)),
                0,
                10,
                1,
                1,
                true,
                true);
        when(transactionService.listTransactions(any(), any())).thenReturn(page);

        mockMvc.perform(get("/api/v1/transactions")
                        .param("status", "CREATED")
                        .param("providerCode", "UPI_SIM_PRIMARY")
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(txId.toString()));
    }

    @Test
    void createTransactionReturns409WhenIdempotencyConflictThrown() throws Exception {
        doThrow(new IdempotencyConflictException("idem-conflict-key"))
                .when(idempotencyService)
                .execute(eq("idem-conflict-key"), any(), any(), any(Integer.class), any(), any(), any());

        String body = """
                {
                  "amount": 500.00,
                  "currency": "INR",
                  "providerCode": "UPI_SIM_PRIMARY",
                  "payerIdentifier": "alice@flowsim",
                  "payeeIdentifier": "merchant@flowsim"
                }
                """;

        mockMvc.perform(post("/api/v1/transactions")
                        .header("Idempotency-Key", "idem-conflict-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));
    }

    private TransactionResponse sampleResponse(UUID id, TransactionStatus status) {
        Instant now = Instant.parse("2026-12-27T16:30:00Z");
        return new TransactionResponse(
                id,
                "FG-TXN-20261227-CTRL001",
                "idem-ctrl-001",
                "UPI_SIM_PRIMARY",
                "Simulated UPI Rail",
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("1250.5000"),
                "INR",
                status,
                status == TransactionStatus.CREATED
                        ? Set.of(TransactionStatus.PROCESSING, TransactionStatus.FAILED)
                        : status.allowedTransitions(),
                null,
                "req-create-001",
                null,
                0,
                Map.of("invoice", "INV-42"),
                null,
                now,
                now);
    }
}
