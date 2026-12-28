package com.flowguard.backend.modules.messaging.repository;

import com.flowguard.backend.modules.messaging.entity.ProcessedKafkaEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedKafkaEventRepository extends JpaRepository<ProcessedKafkaEvent, UUID> {

    boolean existsByEventIdAndConsumerGroup(String eventId, String consumerGroup);

    @Query("SELECT COALESCE(MAX(p.sequenceNumber), 0) FROM ProcessedKafkaEvent p "
            + "WHERE p.aggregateId = :aggregateId AND p.consumerGroup = :consumerGroup")
    long findMaxSequenceNumber(
            @Param("aggregateId") UUID aggregateId, @Param("consumerGroup") String consumerGroup);

    List<ProcessedKafkaEvent> findByAggregateIdAndConsumerGroupOrderBySequenceNumberAsc(
            UUID aggregateId, String consumerGroup);

    long countByConsumerGroup(String consumerGroup);
}
