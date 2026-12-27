package com.flowguard.backend.modules.reconciliation.repository;

import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.modules.reconciliation.entity.ReconciliationRecord;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationRecordRepository extends JpaRepository<ReconciliationRecord, UUID> {

    List<ReconciliationRecord> findByTransactionIdOrderByFlaggedAtDesc(UUID transactionId);

    List<ReconciliationRecord> findByStatusOrderByFlaggedAtAsc(ReconciliationStatus status);
}
