package com.flowguard.backend.modules.monitoring.repository;

import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AnomalyAlertRepository
        extends JpaRepository<AnomalyAlert, UUID>, JpaSpecificationExecutor<AnomalyAlert> {

    List<AnomalyAlert> findByStatusAndSeverityOrderByDetectedAtDesc(
            AnomalyAlertStatus status, AnomalySeverity severity);

    List<AnomalyAlert> findByTransactionId(UUID transactionId);

    List<AnomalyAlert> findByPaymentProviderId(UUID paymentProviderId);

    long countByStatus(AnomalyAlertStatus status);

    @EntityGraph(attributePaths = {"transaction", "paymentProvider"})
    List<AnomalyAlert> findTop10ByOrderByDetectedAtDesc();
}
