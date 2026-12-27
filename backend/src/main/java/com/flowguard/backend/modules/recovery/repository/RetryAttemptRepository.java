package com.flowguard.backend.modules.recovery.repository;

import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RetryAttemptRepository extends JpaRepository<RetryAttempt, UUID> {

    List<RetryAttempt> findByTransactionIdOrderByAttemptNumberAsc(UUID transactionId);

    Optional<RetryAttempt> findByTransactionIdAndAttemptNumber(UUID transactionId, int attemptNumber);

    Optional<RetryAttempt> findFirstByTransactionIdAndStatusInOrderByAttemptNumberDesc(
            UUID transactionId, Collection<RetryStatus> statuses);

    @Query("SELECT COALESCE(MAX(r.attemptNumber), 0) FROM RetryAttempt r WHERE r.transaction.id = :txId")
    int findMaxAttemptNumberByTransactionId(@Param("txId") UUID transactionId);

    @EntityGraph(attributePaths = {"transaction", "transaction.paymentProvider"})
    List<RetryAttempt> findByStatusAndScheduledAtLessThanEqualOrderByScheduledAtAsc(
            RetryStatus status, Instant now);
}
