package com.flowguard.backend.modules.transaction.repository;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionEventRepository extends JpaRepository<TransactionEvent, UUID> {

    List<TransactionEvent> findByTransactionIdOrderByOccurredAtAsc(UUID transactionId);

    List<TransactionEvent> findByTransactionIdOrderBySequenceNumberAsc(UUID transactionId);

    List<TransactionEvent> findByTransactionIdAndEventTypeOrderBySequenceNumberAsc(
            UUID transactionId, EventType eventType);

    @Query("SELECT COALESCE(MAX(e.sequenceNumber), 0) FROM TransactionEvent e WHERE e.transaction.id = :transactionId")
    long findMaxSequenceNumberByTransactionId(@Param("transactionId") UUID transactionId);

    List<TransactionEvent> findByEventTypeOrderByOccurredAtDesc(EventType eventType);

    List<TransactionEvent> findByCorrelationIdOrderByOccurredAtAsc(String correlationId);

    List<TransactionEvent> findTop15ByOrderByOccurredAtDesc();
}
