package com.flowguard.backend.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.enums.UserRole;
import com.flowguard.backend.config.ClockConfig;
import com.flowguard.backend.config.JpaAuditingConfig;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.auth.repository.UserRepository;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import com.flowguard.backend.modules.idempotency.repository.IdempotencyRecordRepository;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import com.flowguard.backend.modules.monitoring.entity.AuditLog;
import com.flowguard.backend.modules.monitoring.repository.AnomalyAlertRepository;
import com.flowguard.backend.modules.monitoring.repository.AuditLogRepository;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.repository.ProviderResponseRepository;
import com.flowguard.backend.modules.reconciliation.entity.ReconciliationRecord;
import com.flowguard.backend.modules.reconciliation.repository.ReconciliationRecordRepository;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import com.flowguard.backend.modules.recovery.repository.RetryAttemptRepository;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

/**
 * Verifies Flyway schema migration, Hibernate {@code ddl-auto=validate} alignment,
 * entity relationships across all 10 domain entities, UTC JPA auditing, optimistic
 * locking, monetary BigDecimal precision, and database unique/check constraints.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ClockConfig.class, JpaAuditingConfig.class})
class PersistenceSchemaAndEntityMappingTest {

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private TransactionEventRepository transactionEventRepository;

    @Autowired
    private RetryAttemptRepository retryAttemptRepository;

    @Autowired
    private ProviderResponseRepository providerResponseRepository;

    @Autowired
    private ReconciliationRecordRepository reconciliationRecordRepository;

    @Autowired
    private AnomalyAlertRepository anomalyAlertRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void persistsAndReloadsCompleteTenEntityGraphWithAuditingAndPrecision() {
        Instant now = Instant.parse("2026-12-27T16:00:00Z");

        User operator = userRepository.save(new User(
                "op.alice",
                "alice@flowguard.local",
                "$2a$12$exampleBcryptHashValueOnlyForTesting000000000000000000",
                "Alice Operator",
                UserRole.OPERATOR));

        PaymentProvider provider = paymentProviderRepository.save(new PaymentProvider(
                "UPI_SIM_PRIMARY",
                "Simulated UPI Rail Primary",
                ProviderStatus.ACTIVE,
                180,
                new BigDecimal("0.0250"),
                new BigDecimal("0.0100"),
                3));

        Transaction tx = transactionRepository.save(new Transaction(
                "FG-TXN-20261227-0001",
                "idem-key-0001",
                provider,
                operator,
                "payer@flowsim",
                "merchant@flowsim",
                new BigDecimal("1250.7550"),
                "INR",
                TransactionStatus.PROCESSING,
                "cid-persistence-001"));

        IdempotencyRecord idempotency = new IdempotencyRecord(
                "idem-key-0001",
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                "POST /api/v1/transactions",
                IdempotencyStatus.COMPLETED,
                now.plus(24, ChronoUnit.HOURS));
        idempotency.setTransaction(tx);
        idempotency.setResponseHttpStatus(201);
        idempotency.setResponsePayload("{\"referenceCode\":\"FG-TXN-20261227-0001\"}");
        idempotencyRecordRepository.save(idempotency);

        TransactionEvent event = transactionEventRepository.save(new TransactionEvent(
                tx,
                EventType.STATUS_CHANGED,
                TransactionStatus.CREATED,
                TransactionStatus.PROCESSING,
                "cid-persistence-001",
                "op.alice",
                "{\"note\":\"dispatched to provider\"}",
                now));

        RetryAttempt retry = retryAttemptRepository.save(new RetryAttempt(
                tx,
                1,
                RetryStatus.SCHEDULED,
                2000L,
                now.plusSeconds(2)));

        ProviderResponse providerResponse = providerResponseRepository.save(new ProviderResponse(
                tx,
                provider,
                retry,
                ProviderOutcome.TIMEOUT,
                "PROV-REF-9001",
                504,
                "GATEWAY_TIMEOUT",
                "Upstream payment switch timed out",
                3120L,
                "{\"raw\":\"timeout\"}",
                now.plusSeconds(3)));

        ReconciliationRecord reconciliation = new ReconciliationRecord(
                tx,
                ReconciliationStatus.OPEN,
                TransactionStatus.PENDING,
                new BigDecimal("1250.7550"),
                "Provider timed out during settlement",
                now.plusSeconds(30));
        reconciliation.setResolvedBy(operator);
        reconciliation.setProviderReportedStatus(TransactionStatus.SUCCESS);
        reconciliation.setProviderReportedAmount(new BigDecimal("1250.7550"));
        reconciliationRecordRepository.save(reconciliation);

        AnomalyAlert alert = new AnomalyAlert(
                tx,
                provider,
                "LATENCY_SPIKE",
                AnomalySeverity.HIGH,
                AnomalyAlertStatus.OPEN,
                new BigDecimal("0.9125"),
                "Provider latency exceeded P99 threshold",
                "{\"latencyMs\":3120}",
                now.plusSeconds(4));
        alert.setAcknowledgedBy(operator);
        anomalyAlertRepository.save(alert);

        AuditLog auditLog = auditLogRepository.save(new AuditLog(
                operator,
                "op.alice",
                "RECONCILIATION_FLAGGED",
                "Transaction",
                tx.getId(),
                "cid-persistence-001",
                "127.0.0.1",
                "{\"reason\":\"timeout\"}",
                now.plusSeconds(31)));

        entityManager.flush();
        entityManager.clear();

        User loadedUser = userRepository.findByUsername("op.alice").orElseThrow();
        assertThat(loadedUser.getId()).isNotNull();
        assertThat(loadedUser.getRole()).isEqualTo(UserRole.OPERATOR);
        assertThat(loadedUser.getCreatedAt()).isNotNull();
        assertThat(loadedUser.getUpdatedAt()).isNotNull();

        PaymentProvider loadedProvider = paymentProviderRepository.findByCode("UPI_SIM_PRIMARY").orElseThrow();
        assertThat(loadedProvider.getFailureRate()).isEqualByComparingTo("0.0250");
        assertThat(loadedProvider.getTimeoutRate()).isEqualByComparingTo("0.0100");

        Transaction loadedTx = transactionRepository.findByReferenceCode("FG-TXN-20261227-0001").orElseThrow();
        assertThat(loadedTx.getAmount()).isEqualByComparingTo("1250.7550");
        assertThat(loadedTx.getCurrency()).isEqualTo("INR");
        assertThat(loadedTx.getStatus()).isEqualTo(TransactionStatus.PROCESSING);
        assertThat(loadedTx.getPaymentProvider().getId()).isEqualTo(loadedProvider.getId());
        assertThat(loadedTx.getInitiatedBy().getId()).isEqualTo(loadedUser.getId());
        assertThat(loadedTx.getVersion()).isEqualTo(0L);
        assertThat(loadedTx.getCreatedAt()).isNotNull();
        assertThat(loadedTx.getUpdatedAt()).isNotNull();

        IdempotencyRecord loadedIdem = idempotencyRecordRepository.findByIdempotencyKey("idem-key-0001").orElseThrow();
        assertThat(loadedIdem.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(loadedIdem.getTransaction().getId()).isEqualTo(loadedTx.getId());

        List<TransactionEvent> loadedEvents = transactionEventRepository
                .findByTransactionIdOrderByOccurredAtAsc(loadedTx.getId());
        assertThat(loadedEvents).hasSize(1);
        assertThat(loadedEvents.get(0).getId()).isEqualTo(event.getId());
        assertThat(loadedEvents.get(0).getEventType()).isEqualTo(EventType.STATUS_CHANGED);

        RetryAttempt loadedRetry = retryAttemptRepository
                .findByTransactionIdAndAttemptNumber(loadedTx.getId(), 1)
                .orElseThrow();
        assertThat(loadedRetry.getStatus()).isEqualTo(RetryStatus.SCHEDULED);
        assertThat(loadedRetry.getBackoffDelayMs()).isEqualTo(2000L);

        List<ProviderResponse> loadedResponses = providerResponseRepository
                .findByRetryAttemptId(loadedRetry.getId());
        assertThat(loadedResponses).hasSize(1);
        assertThat(loadedResponses.get(0).getId()).isEqualTo(providerResponse.getId());
        assertThat(loadedResponses.get(0).getOutcome()).isEqualTo(ProviderOutcome.TIMEOUT);

        List<ReconciliationRecord> loadedReconciliations = reconciliationRecordRepository
                .findByStatusOrderByFlaggedAtAsc(ReconciliationStatus.OPEN);
        assertThat(loadedReconciliations).hasSize(1);
        assertThat(loadedReconciliations.get(0).getExpectedAmount()).isEqualByComparingTo("1250.7550");
        assertThat(loadedReconciliations.get(0).getResolvedBy().getId()).isEqualTo(loadedUser.getId());

        List<AnomalyAlert> loadedAlerts = anomalyAlertRepository
                .findByStatusAndSeverityOrderByDetectedAtDesc(AnomalyAlertStatus.OPEN, AnomalySeverity.HIGH);
        assertThat(loadedAlerts).hasSize(1);
        assertThat(loadedAlerts.get(0).getAnomalyScore()).isEqualByComparingTo("0.9125");
        assertThat(loadedAlerts.get(0).getAcknowledgedBy().getId()).isEqualTo(loadedUser.getId());

        List<AuditLog> loadedAudits = auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtDesc("Transaction", loadedTx.getId());
        assertThat(loadedAudits).hasSize(1);
        assertThat(loadedAudits.get(0).getId()).isEqualTo(auditLog.getId());
        assertThat(loadedAudits.get(0).getActor().getId()).isEqualTo(loadedUser.getId());
    }

    @Test
    void incrementsOptimisticLockVersionAndPreservesCreatedAtOnUpdate() {
        PaymentProvider provider = paymentProviderRepository.save(new PaymentProvider(
                "UPI_SIM_FAST",
                "Simulated Fast Rail",
                ProviderStatus.ACTIVE,
                40,
                new BigDecimal("0.0050"),
                new BigDecimal("0.0010"),
                2));

        Transaction tx = transactionRepository.saveAndFlush(new Transaction(
                "FG-TXN-20261227-0002",
                "idem-key-0002",
                provider,
                null,
                "bob@flowsim",
                "shop@flowsim",
                new BigDecimal("499.9900"),
                "INR",
                TransactionStatus.CREATED,
                "cid-persistence-002"));

        Instant originalCreatedAt = tx.getCreatedAt();
        Long initialVersion = tx.getVersion();

        tx.setStatus(TransactionStatus.PROCESSING);
        tx.setProviderTransactionRef("EXT-REF-123");
        transactionRepository.saveAndFlush(tx);
        entityManager.clear();

        Transaction reloaded = transactionRepository.findById(tx.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(TransactionStatus.PROCESSING);
        assertThat(reloaded.getProviderTransactionRef()).isEqualTo("EXT-REF-123");
        assertThat(reloaded.getVersion()).isEqualTo(initialVersion + 1);
        assertThat(reloaded.getCreatedAt()).isEqualTo(originalCreatedAt);
        assertThat(reloaded.getUpdatedAt()).isAfterOrEqualTo(originalCreatedAt);
    }

    @Test
    void enforcesUniqueConstraintsOnUsernameProviderCodeAndRetryAttemptNumber() {
        userRepository.saveAndFlush(new User(
                "admin.one",
                "admin1@flowguard.local",
                "$2a$12$hash1",
                "Admin One",
                UserRole.ADMIN));

        assertThatThrownBy(() -> userRepository.saveAndFlush(new User(
                "admin.one",
                "admin2@flowguard.local",
                "$2a$12$hash2",
                "Admin Duplicate",
                UserRole.ADMIN)))
                .isInstanceOf(DataIntegrityViolationException.class);
        entityManager.clear();

        PaymentProvider provider = paymentProviderRepository.saveAndFlush(new PaymentProvider(
                "IMPS_SIM_01",
                "Simulated IMPS",
                ProviderStatus.ACTIVE,
                120,
                new BigDecimal("0.0100"),
                new BigDecimal("0.0050"),
                3));

        Transaction tx = transactionRepository.saveAndFlush(new Transaction(
                "FG-TXN-20261227-0003",
                "idem-key-0003",
                provider,
                null,
                "c@flowsim",
                "d@flowsim",
                new BigDecimal("100.0000"),
                "INR",
                TransactionStatus.FAILED,
                "cid-persistence-003"));

        Instant scheduledAt = Instant.parse("2026-12-27T16:10:00Z");
        retryAttemptRepository.saveAndFlush(
                new RetryAttempt(tx, 1, RetryStatus.SCHEDULED, 1000L, scheduledAt));

        assertThatThrownBy(() -> retryAttemptRepository.saveAndFlush(
                new RetryAttempt(tx, 1, RetryStatus.SCHEDULED, 2000L, scheduledAt)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesCheckConstraintsOnPositiveAmountAndBoundedAnomalyScore() {
        PaymentProvider provider = paymentProviderRepository.saveAndFlush(new PaymentProvider(
                "UPI_SIM_CHECK",
                "Check Constraint Provider",
                ProviderStatus.ACTIVE,
                50,
                new BigDecimal("0.0000"),
                new BigDecimal("0.0000"),
                1));

        assertThatThrownBy(() -> transactionRepository.saveAndFlush(new Transaction(
                "FG-TXN-INVALID-AMT",
                "idem-key-invalid-amt",
                provider,
                null,
                "p@flowsim",
                "q@flowsim",
                BigDecimal.ZERO,
                "INR",
                TransactionStatus.CREATED,
                "cid-invalid-amt")))
                .isInstanceOf(DataIntegrityViolationException.class);
        entityManager.clear();

        assertThatThrownBy(() -> anomalyAlertRepository.saveAndFlush(new AnomalyAlert(
                null,
                null,
                "SCORE_OUT_OF_RANGE",
                AnomalySeverity.CRITICAL,
                AnomalyAlertStatus.OPEN,
                new BigDecimal("1.5000"),
                "Score exceeds 1.0 upper bound",
                null,
                Instant.parse("2026-12-27T16:15:00Z"))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
