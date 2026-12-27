package com.flowguard.backend.modules.monitoring.repository;

import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnomalyAlertRepository extends JpaRepository<AnomalyAlert, UUID> {

    List<AnomalyAlert> findByStatusAndSeverityOrderByDetectedAtDesc(
            AnomalyAlertStatus status, AnomalySeverity severity);

    List<AnomalyAlert> findByTransactionId(UUID transactionId);

    List<AnomalyAlert> findByPaymentProviderId(UUID paymentProviderId);
}
