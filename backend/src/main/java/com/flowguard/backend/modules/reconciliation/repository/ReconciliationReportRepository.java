package com.flowguard.backend.modules.reconciliation.repository;

import com.flowguard.backend.modules.reconciliation.entity.ReconciliationReport;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationReportRepository extends JpaRepository<ReconciliationReport, UUID> {

    List<ReconciliationReport> findAllByOrderByExecutedAtDesc();

    List<ReconciliationReport> findByProviderCodeOrderByExecutedAtDesc(String providerCode);
}
