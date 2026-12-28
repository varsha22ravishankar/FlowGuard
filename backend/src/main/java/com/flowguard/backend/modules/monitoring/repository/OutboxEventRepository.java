package com.flowguard.backend.modules.monitoring.repository;

import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.modules.monitoring.entity.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc(
            String aggregateType, UUID aggregateId);

    List<OutboxEvent> findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
            OutboxEventStatus status, Instant now, Pageable pageable);

    List<OutboxEvent> findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAscSequenceNumberAsc(
            OutboxEventStatus status, Instant now, Pageable pageable);

    /**
     * Multi-instance safe batch claim using PostgreSQL {@code FOR UPDATE SKIP LOCKED}
     * so concurrent relay workers never contend on or double-publish the same outbox rows.
     */
    @Query(
            value = "SELECT * FROM outbox_events "
                    + "WHERE status = 'PENDING' AND next_attempt_at <= :now "
                    + "ORDER BY created_at ASC, sequence_number ASC "
                    + "LIMIT :limit "
                    + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    List<OutboxEvent> findPendingForUpdateSkipLocked(
            @Param("now") Instant now, @Param("limit") int limit);

    long countByStatus(OutboxEventStatus status);
}
