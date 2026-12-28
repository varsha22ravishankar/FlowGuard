package com.flowguard.backend.modules.recovery.repository;

import com.flowguard.backend.common.enums.DeadLetterStatus;
import com.flowguard.backend.modules.recovery.entity.DeadLetterEntry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeadLetterEntryRepository extends JpaRepository<DeadLetterEntry, UUID> {

    @EntityGraph(attributePaths = {"transaction", "paymentProvider"})
    Optional<DeadLetterEntry> findByTransactionId(UUID transactionId);

    boolean existsByTransactionId(UUID transactionId);

    @EntityGraph(attributePaths = {"transaction", "paymentProvider"})
    List<DeadLetterEntry> findByStatusOrderByDeadLetteredAtDesc(DeadLetterStatus status);

    @EntityGraph(attributePaths = {"transaction", "paymentProvider"})
    List<DeadLetterEntry> findAllByOrderByDeadLetteredAtDesc();

    long countByStatus(DeadLetterStatus status);
}
