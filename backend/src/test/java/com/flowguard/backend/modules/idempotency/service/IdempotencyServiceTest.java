package com.flowguard.backend.modules.idempotency.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.IdempotencyConflictException;
import com.flowguard.backend.common.exception.IdempotencyInProgressException;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import com.flowguard.backend.modules.idempotency.service.RequestHashCalculator.CanonicalRequest;
import com.flowguard.backend.modules.transaction.dto.CreateTransactionRequest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-27T17:15:00Z");

    @Mock
    private IdempotencyStore idempotencyStore;

    private ObjectMapper objectMapper;
    private RequestHashCalculator hashCalculator;
    private IdempotencyServiceImpl idempotencyService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        hashCalculator = new RequestHashCalculator(objectMapper);
        idempotencyService = new IdempotencyServiceImpl(
                idempotencyStore,
                hashCalculator,
                objectMapper,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                24L,
                3,
                1L);
    }

    @Test
    void requestHashNormalizesDecimalScaleAndMetadataKeyOrderButDetectsMutations() {
        Map<String, Object> metaA = new LinkedHashMap<>();
        metaA.put("b", 2);
        metaA.put("a", "one");

        Map<String, Object> metaB = new LinkedHashMap<>();
        metaB.put("a", "one");
        metaB.put("b", 2);

        CreateTransactionRequest req1 = new CreateTransactionRequest(
                new BigDecimal("100.50"), "INR", "UPI_SIM", "alice@sim", "bob@sim", metaA);
        CreateTransactionRequest req2 = new CreateTransactionRequest(
                new BigDecimal("100.5000"), "INR", "UPI_SIM", "alice@sim", "bob@sim", metaB);
        CreateTransactionRequest mutatedAmount = new CreateTransactionRequest(
                new BigDecimal("100.51"), "INR", "UPI_SIM", "alice@sim", "bob@sim", metaA);

        CanonicalRequest fp1 = hashCalculator.fingerprint("POST /api/v1/transactions", req1);
        CanonicalRequest fp2 = hashCalculator.fingerprint("POST /api/v1/transactions", req2);
        CanonicalRequest fpMutated = hashCalculator.fingerprint("POST /api/v1/transactions", mutatedAmount);
        CanonicalRequest fpOtherEndpoint = hashCalculator.fingerprint("POST /api/v1/other", req1);

        assertThat(fp1.sha256Hex()).isEqualTo(fp2.sha256Hex());
        assertThat(fp1.sha256Hex()).isNotEqualTo(fpMutated.sha256Hex());
        assertThat(fp1.sha256Hex()).isNotEqualTo(fpOtherEndpoint.sha256Hex());
    }

    @Test
    void executeClaimsRunsActionOnceAndMarksCompleted() {
        UUID recordId = UUID.randomUUID();
        UUID txId = UUID.randomUUID();
        SamplePayload payload = new SamplePayload(txId, "FG-TXN-1");

        IdempotencyRecord claimed = new IdempotencyRecord(
                "idem-fresh-1", "hash", "POST /api/v1/transactions", IdempotencyStatus.IN_PROGRESS, FIXED_NOW);
        ReflectionTestUtils.setField(claimed, "id", recordId);

        when(idempotencyStore.claim(eq("idem-fresh-1"), anyString(), anyString(), anyString(), any()))
                .thenReturn(claimed);

        AtomicInteger executions = new AtomicInteger();
        IdempotencyExecutionResult<SamplePayload> result = idempotencyService.execute(
                "idem-fresh-1",
                "POST /api/v1/transactions",
                Map.of("amount", 100),
                201,
                SamplePayload.class,
                SamplePayload::id,
                () -> {
                    executions.incrementAndGet();
                    return payload;
                });

        assertThat(result.replayed()).isFalse();
        assertThat(result.httpStatus()).isEqualTo(201);
        assertThat(result.body()).isEqualTo(payload);
        assertThat(executions.get()).isEqualTo(1);
        verify(idempotencyStore).markCompleted(eq(recordId), eq(txId), eq(201), anyString());
    }

    @Test
    void executeReplaysCachedResultOnDuplicateIdenticalRequestWithoutReExecutingAction() throws Exception {
        Map<String, Object> req = Map.of("amount", new BigDecimal("250.00"));
        CanonicalRequest fp = hashCalculator.fingerprint("POST /api/v1/transactions", req);
        SamplePayload original = new SamplePayload(UUID.randomUUID(), "FG-TXN-ORIG");

        IdempotencyRecord existing = new IdempotencyRecord(
                "idem-dup-1", fp.sha256Hex(), "POST /api/v1/transactions", IdempotencyStatus.COMPLETED, FIXED_NOW.plusSeconds(3600));
        existing.setResponseHttpStatus(201);
        existing.setResponsePayload(objectMapper.writeValueAsString(original));

        when(idempotencyStore.claim(eq("idem-dup-1"), anyString(), anyString(), anyString(), any()))
                .thenThrow(new DataIntegrityViolationException("uq_idempotency_records_key"));
        when(idempotencyStore.findWithTransaction("idem-dup-1")).thenReturn(Optional.of(existing));

        AtomicInteger executions = new AtomicInteger();
        IdempotencyExecutionResult<SamplePayload> result = idempotencyService.execute(
                "idem-dup-1",
                "POST /api/v1/transactions",
                req,
                201,
                SamplePayload.class,
                SamplePayload::id,
                () -> {
                    executions.incrementAndGet();
                    return new SamplePayload(UUID.randomUUID(), "SHOULD-NOT-RUN");
                });

        assertThat(result.replayed()).isTrue();
        assertThat(result.httpStatus()).isEqualTo(201);
        assertThat(result.body()).isEqualTo(original);
        assertThat(executions.get()).isZero();
        verify(idempotencyStore, never()).markCompleted(any(), any(), anyInt(), anyString());
    }

    @Test
    void executeRejectsDifferentPayloadForExistingKeyWithConflictException() {
        IdempotencyRecord existing = new IdempotencyRecord(
                "idem-conflict-1",
                "different-hash-from-original-request",
                "POST /api/v1/transactions",
                IdempotencyStatus.COMPLETED,
                FIXED_NOW.plusSeconds(3600));

        when(idempotencyStore.claim(eq("idem-conflict-1"), anyString(), anyString(), anyString(), any()))
                .thenThrow(new DataIntegrityViolationException("uq_idempotency_records_key"));
        when(idempotencyStore.findWithTransaction("idem-conflict-1")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> idempotencyService.execute(
                "idem-conflict-1",
                "POST /api/v1/transactions",
                Map.of("amount", 999),
                201,
                SamplePayload.class,
                SamplePayload::id,
                () -> new SamplePayload(UUID.randomUUID(), "NEVER")))
                .isInstanceOf(IdempotencyConflictException.class);

        verify(idempotencyStore).recordTransactionEvent(any(), eq(EventType.IDEMPOTENCY_CONFLICT), anyString());
    }

    @Test
    void executeWaitsForInProgressWinnerAndThrowsIfStillInFlightAfterTimeout() throws Exception {
        Map<String, Object> req = Map.of("amount", 500);
        CanonicalRequest fp = hashCalculator.fingerprint("POST /api/v1/transactions", req);
        SamplePayload original = new SamplePayload(UUID.randomUUID(), "FG-TXN-RACE");

        IdempotencyRecord inProgress = new IdempotencyRecord(
                "idem-race-1", fp.sha256Hex(), "POST /api/v1/transactions", IdempotencyStatus.IN_PROGRESS, FIXED_NOW.plusSeconds(3600));
        IdempotencyRecord completed = new IdempotencyRecord(
                "idem-race-1", fp.sha256Hex(), "POST /api/v1/transactions", IdempotencyStatus.COMPLETED, FIXED_NOW.plusSeconds(3600));
        completed.setResponseHttpStatus(201);
        completed.setResponsePayload(objectMapper.writeValueAsString(original));

        when(idempotencyStore.claim(eq("idem-race-1"), anyString(), anyString(), anyString(), any()))
                .thenThrow(new DataIntegrityViolationException("uq_idempotency_records_key"));
        when(idempotencyStore.findWithTransaction("idem-race-1"))
                .thenReturn(Optional.of(inProgress))
                .thenReturn(Optional.of(completed));

        IdempotencyExecutionResult<SamplePayload> replayed = idempotencyService.execute(
                "idem-race-1", "POST /api/v1/transactions", req, 201, SamplePayload.class, SamplePayload::id,
                () -> new SamplePayload(UUID.randomUUID(), "NEVER"));

        assertThat(replayed.replayed()).isTrue();
        assertThat(replayed.body()).isEqualTo(original);

        // If winner stays IN_PROGRESS beyond bounded retries -> 409 IDEMPOTENCY_IN_PROGRESS
        when(idempotencyStore.claim(eq("idem-stuck-1"), anyString(), anyString(), anyString(), any()))
                .thenThrow(new DataIntegrityViolationException("uq_idempotency_records_key"));
        IdempotencyRecord stuck = new IdempotencyRecord(
                "idem-stuck-1", fp.sha256Hex(), "POST /api/v1/transactions", IdempotencyStatus.IN_PROGRESS, FIXED_NOW.plusSeconds(3600));
        when(idempotencyStore.findWithTransaction("idem-stuck-1")).thenReturn(Optional.of(stuck));

        assertThatThrownBy(() -> idempotencyService.execute(
                "idem-stuck-1", "POST /api/v1/transactions", req, 201, SamplePayload.class, SamplePayload::id,
                () -> new SamplePayload(UUID.randomUUID(), "NEVER")))
                .isInstanceOf(IdempotencyInProgressException.class);
    }

    @Test
    void executeReleasesClaimOnFailureAndRejectsInvalidKeyFormat() {
        UUID recordId = UUID.randomUUID();
        IdempotencyRecord claimed = new IdempotencyRecord(
                "idem-fail-1", "hash", "POST /api/v1/transactions", IdempotencyStatus.IN_PROGRESS, FIXED_NOW);
        ReflectionTestUtils.setField(claimed, "id", recordId);

        when(idempotencyStore.claim(eq("idem-fail-1"), anyString(), anyString(), anyString(), any()))
                .thenReturn(claimed);

        assertThatThrownBy(() -> idempotencyService.execute(
                "idem-fail-1",
                "POST /api/v1/transactions",
                Map.of("amount", 10),
                201,
                SamplePayload.class,
                SamplePayload::id,
                () -> {
                    throw new IllegalStateException("Simulated pre-dispatch failure");
                }))
                .isInstanceOf(IllegalStateException.class);

        verify(idempotencyStore).releaseClaim(recordId);

        assertThatThrownBy(() -> idempotencyService.execute(
                "invalid key with spaces!",
                "POST /api/v1/transactions",
                Map.of("amount", 10),
                201,
                SamplePayload.class,
                SamplePayload::id,
                () -> new SamplePayload(UUID.randomUUID(), "NEVER")))
                .isInstanceOf(BadRequestException.class);
    }

    public record SamplePayload(UUID id, String ref) {
    }
}
