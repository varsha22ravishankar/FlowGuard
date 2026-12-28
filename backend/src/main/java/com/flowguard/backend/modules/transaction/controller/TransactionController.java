package com.flowguard.backend.modules.transaction.controller;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.modules.idempotency.service.IdempotencyExecutionResult;
import com.flowguard.backend.modules.idempotency.service.IdempotencyService;
import com.flowguard.backend.modules.monitoring.dto.AuditLogResponse;
import com.flowguard.backend.modules.monitoring.dto.OutboxEventResponse;
import com.flowguard.backend.modules.provider.dto.ProviderResponseDto;
import com.flowguard.backend.modules.transaction.dto.CreateTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.ProcessTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.TransactionEventResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionFilterCriteria;
import com.flowguard.backend.modules.transaction.dto.TransactionHistoryResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import com.flowguard.backend.modules.transaction.dto.TransitionTransactionStatusRequest;
import com.flowguard.backend.modules.transaction.service.TransactionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API controller for creating, querying, filtering, and managing the lifecycle
 * of financial transactions. Exposes strictly validated DTOs rather than JPA entities
 * and protects mutating create/process endpoints with database-backed idempotency.
 */
@RestController
@RequestMapping("/api/v1/transactions")
@Validated
public class TransactionController {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "createdAt", "updatedAt", "amount", "status", "currency", "referenceCode", "retryCount");

    private final TransactionService transactionService;
    private final IdempotencyService idempotencyService;
    private final Clock clock;

    public TransactionController(
            TransactionService transactionService,
            IdempotencyService idempotencyService,
            Clock clock) {
        this.transactionService = transactionService;
        this.idempotencyService = idempotencyService;
        this.clock = clock;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<TransactionResponse>> createTransaction(
            @Valid @RequestBody CreateTransactionRequest request,
            @RequestHeader(value = IdempotencyService.IDEMPOTENCY_KEY_HEADER, required = false)
                    String idempotencyKey) {
        IdempotencyExecutionResult<TransactionResponse> execution = idempotencyService.execute(
                idempotencyKey,
                "POST /api/v1/transactions",
                request,
                HttpStatus.CREATED.value(),
                TransactionResponse.class,
                TransactionResponse::id,
                () -> transactionService.createTransaction(request, idempotencyKey));
        return toIdempotentResponse(execution);
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PagedResponse<TransactionResponse>>> listTransactions(
            @RequestParam(required = false) TransactionStatus status,
            @RequestParam(required = false) String providerCode,
            @RequestParam(required = false) String currency,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) BigDecimal minAmount,
            @RequestParam(required = false) BigDecimal maxAmount,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir) {

        Sort.Direction direction = parseSortDirection(sortDir);
        String validatedSortBy = validateSortField(sortBy);
        Pageable pageable = PageRequest.of(page, size, Sort.by(direction, validatedSortBy));
        TransactionFilterCriteria criteria = new TransactionFilterCriteria(
                status,
                providerCode,
                currency,
                correlationId,
                minAmount,
                maxAmount,
                createdFrom,
                createdTo);

        PagedResponse<TransactionResponse> result = transactionService.listTransactions(criteria, pageable);
        return ResponseEntity.ok(ApiResponse.ok(result, Instant.now(clock)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<TransactionResponse>> getTransactionById(@PathVariable UUID id) {
        TransactionResponse response = transactionService.getTransactionById(id);
        return ResponseEntity.ok(ApiResponse.ok(response, Instant.now(clock)));
    }

    @GetMapping("/reference/{referenceCode}")
    public ResponseEntity<ApiResponse<TransactionResponse>> getTransactionByReferenceCode(
            @PathVariable String referenceCode) {
        TransactionResponse response = transactionService.getTransactionByReferenceCode(referenceCode);
        return ResponseEntity.ok(ApiResponse.ok(response, Instant.now(clock)));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<ApiResponse<TransactionResponse>> transitionTransactionStatus(
            @PathVariable UUID id,
            @Valid @RequestBody TransitionTransactionStatusRequest request) {
        TransactionResponse updated = transactionService.transitionStatus(id, request);
        return ResponseEntity.ok(ApiResponse.ok(updated, Instant.now(clock)));
    }

    @PostMapping("/{id}/process")
    public ResponseEntity<ApiResponse<TransactionResponse>> processTransaction(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) ProcessTransactionRequest request,
            @RequestHeader(value = IdempotencyService.IDEMPOTENCY_KEY_HEADER, required = false)
                    String idempotencyKey) {
        IdempotencyExecutionResult<TransactionResponse> execution = idempotencyService.execute(
                idempotencyKey,
                "POST /api/v1/transactions/" + id + "/process",
                request != null ? request : Map.of(),
                HttpStatus.OK.value(),
                TransactionResponse.class,
                TransactionResponse::id,
                () -> transactionService.processTransaction(id, request));
        return toIdempotentResponse(execution);
    }

    @PostMapping("/{id}/verify")
    public ResponseEntity<ApiResponse<TransactionResponse>> verifyTransactionStatus(@PathVariable UUID id) {
        TransactionResponse verified = transactionService.verifyTransactionStatus(id);
        return ResponseEntity.ok(ApiResponse.ok(verified, Instant.now(clock)));
    }

    @GetMapping("/{id}/events")
    public ResponseEntity<ApiResponse<List<TransactionEventResponse>>> getTransactionEvents(
            @PathVariable UUID id,
            @RequestParam(required = false) EventType eventType) {
        List<TransactionEventResponse> events = transactionService.getTransactionEvents(id, eventType);
        return ResponseEntity.ok(ApiResponse.ok(events, Instant.now(clock)));
    }

    @GetMapping("/{id}/history")
    public ResponseEntity<ApiResponse<TransactionHistoryResponse>> getTransactionHistory(
            @PathVariable UUID id) {
        TransactionHistoryResponse history = transactionService.getTransactionHistory(id);
        return ResponseEntity.ok(ApiResponse.ok(history, Instant.now(clock)));
    }

    @GetMapping("/{id}/audit-logs")
    public ResponseEntity<ApiResponse<List<AuditLogResponse>>> getTransactionAuditLogs(
            @PathVariable UUID id) {
        List<AuditLogResponse> logs = transactionService.getTransactionAuditLogs(id);
        return ResponseEntity.ok(ApiResponse.ok(logs, Instant.now(clock)));
    }

    @GetMapping("/{id}/outbox-events")
    public ResponseEntity<ApiResponse<List<OutboxEventResponse>>> getTransactionOutboxEvents(
            @PathVariable UUID id) {
        List<OutboxEventResponse> outboxEvents = transactionService.getTransactionOutboxEvents(id);
        return ResponseEntity.ok(ApiResponse.ok(outboxEvents, Instant.now(clock)));
    }

    @GetMapping("/{id}/provider-responses")
    public ResponseEntity<ApiResponse<List<ProviderResponseDto>>> getProviderResponses(
            @PathVariable UUID id) {
        List<ProviderResponseDto> responses = transactionService.getProviderResponses(id);
        return ResponseEntity.ok(ApiResponse.ok(responses, Instant.now(clock)));
    }

    private ResponseEntity<ApiResponse<TransactionResponse>> toIdempotentResponse(
            IdempotencyExecutionResult<TransactionResponse> execution) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(execution.httpStatus());
        if (execution.idempotencyKey() != null) {
            builder.header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, execution.idempotencyKey());
            builder.header(IdempotencyService.IDEMPOTENCY_REPLAYED_HEADER, String.valueOf(execution.replayed()));
        }
        return builder.body(ApiResponse.ok(execution.body(), Instant.now(clock)));
    }

    private Sort.Direction parseSortDirection(String sortDir) {
        try {
            return Sort.Direction.fromString(sortDir.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("sortDir must be either 'asc' or 'desc'");
        }
    }

    private String validateSortField(String sortBy) {
        String trimmed = sortBy != null ? sortBy.trim() : "";
        if (!ALLOWED_SORT_FIELDS.contains(trimmed)) {
            throw new BadRequestException(
                    "Invalid sortBy field '" + trimmed + "'. Allowed fields: " + ALLOWED_SORT_FIELDS);
        }
        return trimmed;
    }
}
