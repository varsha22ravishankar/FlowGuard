package com.flowguard.backend.modules.transaction.repository;

import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository
        extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Transaction t WHERE t.id = :id")
    Optional<Transaction> findByIdForUpdate(@Param("id") UUID id);

    @EntityGraph(attributePaths = "paymentProvider")
    Optional<Transaction> findWithProviderById(UUID id);

    @EntityGraph(attributePaths = "paymentProvider")
    Optional<Transaction> findWithProviderByReferenceCode(String referenceCode);

    @EntityGraph(attributePaths = "paymentProvider")
    List<Transaction> findByStatusInOrderByCreatedAtAsc(Collection<TransactionStatus> statuses);

    Optional<Transaction> findByReferenceCode(String referenceCode);

    Optional<Transaction> findByIdempotencyKey(String idempotencyKey);

    List<Transaction> findByStatusOrderByCreatedAtDesc(TransactionStatus status);

    List<Transaction> findByCorrelationId(String correlationId);

    /** Aggregated counts grouped by status — avoids full-table hydration for dashboard KPIs. */
    @Query("SELECT t.status AS status, COUNT(t) AS count, COALESCE(SUM(t.amount), 0) AS volume "
            + "FROM Transaction t GROUP BY t.status")
    List<StatusAggregateProjection> aggregateByStatus();

    /** Lightweight scalar projection for hourly trend bucketing over a bounded time window. */
    @Query("SELECT t.createdAt AS createdAt, t.status AS status, t.amount AS amount "
            + "FROM Transaction t WHERE t.createdAt >= :since ORDER BY t.createdAt ASC")
    List<TrendSampleProjection> findTrendSamplesSince(@Param("since") Instant since);

    interface StatusAggregateProjection {
        TransactionStatus getStatus();

        long getCount();

        BigDecimal getVolume();
    }

    interface TrendSampleProjection {
        Instant getCreatedAt();

        TransactionStatus getStatus();

        BigDecimal getAmount();
    }
}
