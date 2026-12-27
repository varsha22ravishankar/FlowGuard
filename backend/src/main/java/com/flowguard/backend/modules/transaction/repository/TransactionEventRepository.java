package com.flowguard.backend.modules.transaction.repository;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionEventRepository extends JpaRepository<TransactionEvent, UUID> {

    List<TransactionEvent> findByTransactionIdOrderByOccurredAtAsc(UUID transactionId);

    List<TransactionEvent> findByEventTypeOrderByOccurredAtDesc(EventType eventType);

    List<TransactionEvent> findByCorrelationIdOrderByOccurredAtAsc(String correlationId);
}
