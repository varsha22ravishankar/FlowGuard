package com.flowguard.backend.modules.recovery.service;

import com.flowguard.backend.common.enums.DeadLetterStatus;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker.CircuitBreakerSnapshot;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.dto.DeadLetterResponse;
import com.flowguard.backend.modules.recovery.dto.EligibleRecoveryOverview;
import com.flowguard.backend.modules.recovery.dto.RecoveryActionResult;
import com.flowguard.backend.modules.recovery.dto.RecoveryCycleSummary;
import com.flowguard.backend.modules.recovery.dto.ResolveDeadLetterRequest;
import com.flowguard.backend.modules.recovery.dto.RetryAttemptResponse;
import java.util.List;
import java.util.UUID;

/**
 * Orchestrates FlowGuard's Failure Management and Controlled Recovery Engine.
 */
public interface RecoveryService {

    EligibleRecoveryOverview getEligibleTransactions();

    RecoveryActionResult scheduleRetry(UUID transactionId);

    RecoveryActionResult recoverTransaction(
            UUID transactionId, SimulationScenario scenarioOverride, boolean ignoreBackoffWindow);

    RecoveryCycleSummary runRecoveryCycle(SimulationScenario scenarioOverride);

    List<RetryAttemptResponse> getRetryAttempts(UUID transactionId);

    List<DeadLetterResponse> listDeadLetterEntries(DeadLetterStatus statusFilter);

    DeadLetterResponse resolveDeadLetterEntry(UUID dlqId, ResolveDeadLetterRequest request);

    List<CircuitBreakerSnapshot> getCircuitBreakers();

    CircuitBreakerSnapshot resetCircuitBreaker(String providerCode);
}
