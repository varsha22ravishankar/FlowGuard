package com.flowguard.backend.modules.provider.service;

import com.flowguard.backend.modules.provider.dto.ProviderResponseDto;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.spi.ProviderLedgerRecord;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public module facade used by other FlowGuard modules to dispatch payments,
 * verify ambiguous transaction outcomes, fetch provider settlement records for
 * reconciliation, and query recorded provider telemetry without bypassing the
 * provider module boundary.
 */
public interface ProviderGatewayService {

    default ProviderResponse dispatchPayment(Transaction transaction, SimulationScenario scenario) {
        return dispatchPayment(transaction, scenario, null);
    }

    ProviderResponse dispatchPayment(Transaction transaction, SimulationScenario scenario, RetryAttempt retryAttempt);

    ProviderResponse verifyTransactionStatus(Transaction transaction);

    List<ProviderLedgerRecord> fetchProviderRecords(String providerCode, Instant from, Instant to);

    List<ProviderResponseDto> getRecordedResponses(UUID transactionId);
}
