package com.flowguard.backend.modules.reconciliation.repository;

import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.modules.reconciliation.entity.ReconciliationRecord;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ReconciliationRecordRepository
        extends JpaRepository<ReconciliationRecord, UUID>, JpaSpecificationExecutor<ReconciliationRecord> {

    @EntityGraph(attributePaths = {"transaction", "report"})
    Optional<ReconciliationRecord> findWithDetailsById(UUID id);

    @EntityGraph(attributePaths = {"transaction", "report"})
    List<ReconciliationRecord> findByReportIdOrderByFlaggedAtAsc(UUID reportId);

    List<ReconciliationRecord> findByTransactionIdOrderByFlaggedAtDesc(UUID transactionId);

    List<ReconciliationRecord> findByStatusOrderByFlaggedAtAsc(ReconciliationStatus status);

    long countByStatus(ReconciliationStatus status);
}
