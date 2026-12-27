package com.flowguard.backend.modules.transaction.repository;

import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface TransactionRepository
        extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {

    @EntityGraph(attributePaths = "paymentProvider")
    Optional<Transaction> findWithProviderById(UUID id);

    @EntityGraph(attributePaths = "paymentProvider")
    Optional<Transaction> findWithProviderByReferenceCode(String referenceCode);

    Optional<Transaction> findByReferenceCode(String referenceCode);

    Optional<Transaction> findByIdempotencyKey(String idempotencyKey);

    List<Transaction> findByStatusOrderByCreatedAtDesc(TransactionStatus status);

    List<Transaction> findByCorrelationId(String correlationId);
}
