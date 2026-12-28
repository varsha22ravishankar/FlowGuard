package com.flowguard.backend.modules.monitoring.repository;

import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.modules.monitoring.entity.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc(
            String aggregateType, UUID aggregateId);

    List<OutboxEvent> findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
            OutboxEventStatus status, Instant now, Pageable pageable);

    List<OutboxEvent> findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAscSequenceNumberAsc(
            OutboxEventStatus status, Instant now, Pageable pageable);

    long countByStatus(OutboxEventStatus status);
}
