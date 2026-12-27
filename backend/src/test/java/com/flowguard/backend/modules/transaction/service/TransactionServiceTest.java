package com.flowguard.backend.modules.transaction.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderOperationType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.AmbiguousTransactionStateException;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.InvalidStateTransitionException;
import com.flowguard.backend.common.exception.ProviderUnavailableException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import com.flowguard.backend.modules.monitoring.service.OutboxService;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.service.ProviderGatewayService;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.repository.RetryAttemptRepository;
import com.flowguard.backend.modules.transaction.dto.CreateTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.ProcessTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.TransactionFilterCriteria;
import com.flowguard.backend.modules.transaction.dto.TransactionMapper;
import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import com.flowguard.backend.modules.transaction.dto.TransitionTransactionStatusRequest;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-27T16:30:00Z");

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private TransactionEventService transactionEventService;

    @Mock
    private PaymentProviderRepository paymentProviderRepository;

    @Mock
    private ProviderGatewayService providerGatewayService;

    @Mock
    private RetryAttemptRepository retryAttemptRepository;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private OutboxService outboxService;

    private TransactionServiceImpl transactionService;
    private PaymentProvider activeProvider;

    @BeforeEach
    void setUp() {
        TransactionMapper mapper = new TransactionMapper(new ObjectMapper());
        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        transactionService = new TransactionServiceImpl(
                transactionRepository,
                transactionEventService,
                paymentProviderRepository,
                providerGatewayService,
                retryAttemptRepository,
                auditLogService,
                outboxService,
                mapper,
                fixedClock);

        activeProvider = new PaymentProvider(
                "UPI_SIM_PRIMARY",
                "Simulated UPI Rail",
                ProviderStatus.ACTIVE,
                120,
                new BigDecimal("0.0100"),
                new BigDecimal("0.0050"),
                3);
    }

    @Test
    void createTransactionPersistsEntityGeneratesReferenceAndRecordsCreatedEventAndAudit() {
        CreateTransactionRequest request = new CreateTransactionRequest(
                new BigDecimal("250.5000"),
                "INR",
                "UPI_SIM_PRIMARY",
                "alice@flowsim",
                "merchant@flowsim",
                Map.of("orderId", "ORD-1001", "channel", "MOBILE"));

        UUID generatedId = UUID.randomUUID();
        when(paymentProviderRepository.findByCode("UPI_SIM_PRIMARY")).thenReturn(Optional.of(activeProvider));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(invocation -> {
            Transaction tx = invocation.getArgument(0);
            ReflectionTestUtils.setField(tx, "id", generatedId);
            return tx;
        });

        TransactionResponse response = transactionService.createTransaction(request, "idem-key-123");

        assertThat(response.id()).isEqualTo(generatedId);
        assertThat(response.referenceCode()).startsWith("FG-TXN-20261227-");
        assertThat(response.idempotencyKey()).isEqualTo("idem-key-123");
        assertThat(response.amount()).isEqualByComparingTo("250.5000");
        assertThat(response.currency()).isEqualTo("INR");
        assertThat(response.providerCode()).isEqualTo("UPI_SIM_PRIMARY");
        assertThat(response.status()).isEqualTo(TransactionStatus.CREATED);
        assertThat(response.allowedNextStatuses())
                .containsExactlyInAnyOrder(TransactionStatus.PROCESSING, TransactionStatus.FAILED);
        assertThat(response.metadata()).containsEntry("orderId", "ORD-1001");

        verify(transactionEventService).recordEvent(
                any(Transaction.class),
                eq(EventType.TRANSACTION_CREATED),
                isNull(),
                eq(TransactionStatus.CREATED),
                anyString(),
                eq("SYSTEM"),
                anyString(),
                anyMap(),
                eq(FIXED_NOW));

        verify(auditLogService).record(
                eq("SYSTEM"),
                eq("TRANSACTION_CREATED"),
                eq(TransactionEventService.AGGREGATE_TYPE),
                eq(generatedId),
                anyString(),
                anyMap(),
                eq(FIXED_NOW));
    }

    @Test
    void createTransactionThrowsWhenProviderNotFound() {
        CreateTransactionRequest request = new CreateTransactionRequest(
                new BigDecimal("100.00"),
                "INR",
                "UNKNOWN_RAIL",
                "alice@flowsim",
                "bob@flowsim",
                null);

        when(paymentProviderRepository.findByCode("UNKNOWN_RAIL")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> transactionService.createTransaction(request, null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("UNKNOWN_RAIL");

        verify(transactionRepository, never()).save(any());
        verify(transactionEventService, never()).recordEvent(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void createTransactionThrowsWhenProviderDisabled() {
        PaymentProvider disabledProvider = new PaymentProvider(
                "UPI_DISABLED",
                "Disabled Rail",
                ProviderStatus.DISABLED,
                100,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                0);
        CreateTransactionRequest request = new CreateTransactionRequest(
                new BigDecimal("100.00"),
                "INR",
                "UPI_DISABLED",
                "alice@flowsim",
                "bob@flowsim",
                null);

        when(paymentProviderRepository.findByCode("UPI_DISABLED")).thenReturn(Optional.of(disabledProvider));

        assertThatThrownBy(() -> transactionService.createTransaction(request, null))
                .isInstanceOf(ProviderUnavailableException.class)
                .hasMessageContaining("UPI_DISABLED");

        verify(transactionRepository, never()).save(any());
    }

    @Test
    void transitionStatusAllowsValidTransitionToSuccessAndSetsCompletedAt() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-AAA111",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("500.0000"),
                "INR",
                TransactionStatus.PROCESSING,
                "cid-tx-1");
        ReflectionTestUtils.setField(tx, "id", txId);

        when(transactionRepository.findWithProviderById(txId)).thenReturn(Optional.of(tx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        TransitionTransactionStatusRequest request = new TransitionTransactionStatusRequest(
                TransactionStatus.SUCCESS,
                null,
                "PROV-999",
                "settlement-worker",
                "Settled by upstream rail");

        TransactionResponse updated = transactionService.transitionStatus(txId, request);

        assertThat(updated.status()).isEqualTo(TransactionStatus.SUCCESS);
        assertThat(updated.completedAt()).isEqualTo(FIXED_NOW);
        assertThat(updated.providerTransactionRef()).isEqualTo("PROV-999");
        assertThat(updated.allowedNextStatuses()).isEmpty();

        verify(transactionEventService).recordEvent(
                eq(tx),
                eq(EventType.STATUS_CHANGED),
                eq(TransactionStatus.PROCESSING),
                eq(TransactionStatus.SUCCESS),
                anyString(),
                eq("settlement-worker"),
                eq("Settled by upstream rail"),
                anyMap(),
                eq(FIXED_NOW));
    }

    @Test
    void transitionStatusFromFailedToProcessingIncrementsRetryCount() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-RETRY1",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("500.0000"),
                "INR",
                TransactionStatus.FAILED,
                "cid-retry-1");
        tx.setFailureReason("Temporary bank error");
        ReflectionTestUtils.setField(tx, "id", txId);

        when(transactionRepository.findWithProviderById(txId)).thenReturn(Optional.of(tx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        TransactionResponse updated = transactionService.transitionStatus(
                txId,
                new TransitionTransactionStatusRequest(
                        TransactionStatus.PROCESSING, null, null, "recovery-worker", "Retry attempt 1"));

        assertThat(updated.status()).isEqualTo(TransactionStatus.PROCESSING);
        assertThat(updated.retryCount()).isEqualTo(1);
        assertThat(updated.failureReason()).isNull();
    }

    @Test
    void transitionStatusRejectsInvalidTransitionWithoutSaving() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-INV01",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("100.0000"),
                "INR",
                TransactionStatus.CREATED,
                "cid-inv-1");
        ReflectionTestUtils.setField(tx, "id", txId);

        when(transactionRepository.findWithProviderById(txId)).thenReturn(Optional.of(tx));

        assertThatThrownBy(() -> transactionService.transitionStatus(
                txId,
                new TransitionTransactionStatusRequest(
                        TransactionStatus.SUCCESS, null, null, null, null)))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("CREATED")
                .hasMessageContaining("SUCCESS");

        verify(transactionRepository, never()).save(any());
        verify(transactionEventService, never()).recordEvent(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void getTransactionByIdReturnsDtoAndThrowsWhenMissing() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-GET01",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("75.2500"),
                "INR",
                TransactionStatus.CREATED,
                "cid-get-1");
        ReflectionTestUtils.setField(tx, "id", txId);

        when(transactionRepository.findWithProviderById(txId)).thenReturn(Optional.of(tx));

        TransactionResponse response = transactionService.getTransactionById(txId);
        assertThat(response.id()).isEqualTo(txId);
        assertThat(response.referenceCode()).isEqualTo("FG-TXN-20261227-GET01");

        UUID missingId = UUID.randomUUID();
        when(transactionRepository.findWithProviderById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> transactionService.getTransactionById(missingId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listTransactionsReturnsPagedResponseAndValidatesFilterAndSortBounds() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-PAGE1",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("300.0000"),
                "INR",
                TransactionStatus.CREATED,
                "cid-page-1");
        ReflectionTestUtils.setField(tx, "id", txId);

        Pageable pageable = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "createdAt"));
        when(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(tx), pageable, 1));

        PagedResponse<TransactionResponse> paged = transactionService.listTransactions(
                TransactionFilterCriteria.empty(), pageable);

        assertThat(paged.items()).hasSize(1);
        assertThat(paged.totalElements()).isEqualTo(1);
        assertThat(paged.items().get(0).referenceCode()).isEqualTo("FG-TXN-20261227-PAGE1");

        TransactionFilterCriteria invertedAmount = new TransactionFilterCriteria(
                null, null, null, null, new BigDecimal("500"), new BigDecimal("100"), null, null);
        assertThatThrownBy(() -> transactionService.listTransactions(invertedAmount, pageable))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("minAmount");

        Pageable badSort = PageRequest.of(0, 10, Sort.by(Sort.Direction.ASC, "passwordHash"));
        assertThatThrownBy(() -> transactionService.listTransactions(TransactionFilterCriteria.empty(), badSort))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Unsupported sort field");
    }

    @Test
    void processTransactionMapsTimeoutToReconciliationRequiredNeverFailed() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-TMOUT1",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("400.0000"),
                "INR",
                TransactionStatus.CREATED,
                "cid-tmout-1");
        ReflectionTestUtils.setField(tx, "id", txId);

        ProviderResponse timeoutResponse = new ProviderResponse(
                tx,
                activeProvider,
                null,
                ProviderOperationType.PAYMENT_DISPATCH,
                ProviderOutcome.TIMEOUT,
                null,
                504,
                "SIM_GATEWAY_TIMEOUT",
                "Simulated gateway timeout",
                3000L,
                "{\"req\":1}",
                "{\"res\":504}",
                FIXED_NOW);

        when(transactionRepository.findWithProviderById(txId)).thenReturn(Optional.of(tx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));
        when(providerGatewayService.dispatchPayment(tx, SimulationScenario.TIMEOUT, null)).thenReturn(timeoutResponse);

        TransactionResponse result = transactionService.processTransaction(
                txId, new ProcessTransactionRequest(SimulationScenario.TIMEOUT));

        assertThat(result.status()).isEqualTo(TransactionStatus.RECONCILIATION_REQUIRED);
        assertThat(result.status()).isNotEqualTo(TransactionStatus.FAILED);
        assertThat(result.failureReason()).isNull();

        verify(transactionEventService).recordEvent(
                eq(tx),
                eq(EventType.RECONCILIATION_FLAGGED),
                eq(TransactionStatus.PROCESSING),
                eq(TransactionStatus.RECONCILIATION_REQUIRED),
                anyString(),
                eq("PROVIDER_GATEWAY"),
                anyString(),
                anyMap(),
                eq(FIXED_NOW));
    }

    @Test
    void processTransactionBlocksBlindRetryWhileAmbiguous() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-AMBIG1",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("400.0000"),
                "INR",
                TransactionStatus.RECONCILIATION_REQUIRED,
                "cid-ambig-1");
        ReflectionTestUtils.setField(tx, "id", txId);

        when(transactionRepository.findWithProviderById(txId)).thenReturn(Optional.of(tx));

        assertThatThrownBy(() -> transactionService.processTransaction(
                txId, new ProcessTransactionRequest(SimulationScenario.SUCCESS)))
                .isInstanceOf(AmbiguousTransactionStateException.class)
                .hasMessageContaining("Verify the authoritative outcome");

        verify(providerGatewayService, never()).dispatchPayment(any(), any(), any());
    }

    @Test
    void verifyTransactionStatusResolvesToSuccessOrRemainsAmbiguousWhenStillPending() {
        UUID txId = UUID.randomUUID();
        Transaction tx = new Transaction(
                "FG-TXN-20261227-VER01",
                null,
                activeProvider,
                null,
                "alice@flowsim",
                "merchant@flowsim",
                new BigDecimal("600.0000"),
                "INR",
                TransactionStatus.RECONCILIATION_REQUIRED,
                "cid-ver-1");
        ReflectionTestUtils.setField(tx, "id", txId);

        when(transactionRepository.findWithProviderById(txId)).thenReturn(Optional.of(tx));
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        ProviderResponse stillPending = new ProviderResponse(
                tx, activeProvider, null, ProviderOperationType.STATUS_VERIFICATION,
                ProviderOutcome.PENDING, null, 202, "SIM_STILL_PENDING", "Still in progress",
                40L, "{}", "{}", FIXED_NOW);
        when(providerGatewayService.verifyTransactionStatus(tx)).thenReturn(stillPending);

        TransactionResponse unverified = transactionService.verifyTransactionStatus(txId);
        assertThat(unverified.status()).isEqualTo(TransactionStatus.RECONCILIATION_REQUIRED);

        ProviderResponse verifiedSuccess = new ProviderResponse(
                tx, activeProvider, null, ProviderOperationType.STATUS_VERIFICATION,
                ProviderOutcome.SUCCESS, "SIM-UPISIM-VER1", 200, "SIM_VERIFIED_SUCCESS", "Settled",
                35L, "{}", "{}", FIXED_NOW);
        when(providerGatewayService.verifyTransactionStatus(tx)).thenReturn(verifiedSuccess);

        TransactionResponse resolved = transactionService.verifyTransactionStatus(txId);
        assertThat(resolved.status()).isEqualTo(TransactionStatus.SUCCESS);
        assertThat(resolved.providerTransactionRef()).isEqualTo("SIM-UPISIM-VER1");
        assertThat(resolved.completedAt()).isEqualTo(FIXED_NOW);
    }
}
