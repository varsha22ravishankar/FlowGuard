package com.flowguard.backend.modules.idempotency.repository;

import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {

    @EntityGraph(attributePaths = "transaction")
    Optional<IdempotencyRecord> findWithTransactionByIdempotencyKey(String idempotencyKey);

    Optional<IdempotencyRecord> findByIdempotencyKey(String idempotencyKey);

    List<IdempotencyRecord> findByTransactionId(UUID transactionId);

    List<IdempotencyRecord> findByStatusAndExpiresAtBefore(IdempotencyStatus status, Instant cutoff);

    @Modifying
    @Query("DELETE FROM IdempotencyRecord r WHERE r.id = :id AND r.expiresAt <= :now")
    int deleteIfExpired(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying
    @Query("DELETE FROM IdempotencyRecord r WHERE r.id = :id AND r.status = :status AND r.createdAt < :staleBefore")
    int deleteIfStaleInProgress(
            @Param("id") UUID id,
            @Param("status") IdempotencyStatus status,
            @Param("staleBefore") Instant staleBefore);

    @Modifying
    @Query("DELETE FROM IdempotencyRecord r WHERE r.expiresAt <= :cutoff")
    int deleteAllExpiredBefore(@Param("cutoff") Instant cutoff);
}
