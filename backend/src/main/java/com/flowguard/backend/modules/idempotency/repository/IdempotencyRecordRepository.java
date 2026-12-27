package com.flowguard.backend.modules.idempotency.repository;

import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {

    @EntityGraph(attributePaths = "transaction")
    Optional<IdempotencyRecord> findWithTransactionByIdempotencyKey(String idempotencyKey);

    Optional<IdempotencyRecord> findByIdempotencyKey(String idempotencyKey);

    List<IdempotencyRecord> findByTransactionId(UUID transactionId);

    List<IdempotencyRecord> findByStatusAndExpiresAtBefore(IdempotencyStatus status, Instant cutoff);
}
