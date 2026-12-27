package com.flowguard.backend.modules.recovery.repository;

import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RetryAttemptRepository extends JpaRepository<RetryAttempt, UUID> {

    List<RetryAttempt> findByTransactionIdOrderByAttemptNumberAsc(UUID transactionId);

    Optional<RetryAttempt> findByTransactionIdAndAttemptNumber(UUID transactionId, int attemptNumber);

    List<RetryAttempt> findByStatusAndScheduledAtLessThanEqualOrderByScheduledAtAsc(
            RetryStatus status, Instant now);
}
