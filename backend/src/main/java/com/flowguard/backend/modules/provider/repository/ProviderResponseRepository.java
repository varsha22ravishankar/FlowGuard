package com.flowguard.backend.modules.provider.repository;

import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProviderResponseRepository extends JpaRepository<ProviderResponse, UUID> {

    List<ProviderResponse> findByTransactionIdOrderByReceivedAtAsc(UUID transactionId);

    List<ProviderResponse> findByPaymentProviderIdAndOutcome(UUID paymentProviderId, ProviderOutcome outcome);

    List<ProviderResponse> findByRetryAttemptId(UUID retryAttemptId);

    long countByPaymentProviderId(UUID paymentProviderId);

    long countByPaymentProviderIdAndOutcome(UUID paymentProviderId, ProviderOutcome outcome);

    @Query("SELECT AVG(pr.latencyMs) FROM ProviderResponse pr WHERE pr.paymentProvider.id = :providerId")
    Double findAverageLatencyByProviderId(@Param("providerId") UUID providerId);
}
