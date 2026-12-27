package com.flowguard.backend.modules.recovery.controller;

import com.flowguard.backend.common.enums.DeadLetterStatus;
import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker.CircuitBreakerSnapshot;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.dto.DeadLetterResponse;
import com.flowguard.backend.modules.recovery.dto.EligibleRecoveryOverview;
import com.flowguard.backend.modules.recovery.dto.RecoveryActionResult;
import com.flowguard.backend.modules.recovery.dto.RecoveryCycleSummary;
import com.flowguard.backend.modules.recovery.dto.ResolveDeadLetterRequest;
import com.flowguard.backend.modules.recovery.dto.RetryAttemptResponse;
import com.flowguard.backend.modules.recovery.service.RecoveryService;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for FlowGuard's Failure Management and Controlled Recovery Engine:
 * eligibility discovery, retry scheduling, safe verification-first recovery, Dead
 * Letter Queue management, and circuit-breaker controls.
 */
@RestController
@RequestMapping("/api/v1/recovery")
public class RecoveryController {

    private final RecoveryService recoveryService;
    private final Clock clock;

    public RecoveryController(RecoveryService recoveryService, Clock clock) {
        this.recoveryService = recoveryService;
        this.clock = clock;
    }

    @GetMapping("/eligible")
    public ResponseEntity<ApiResponse<EligibleRecoveryOverview>> getEligibleTransactions() {
        return ResponseEntity.ok(ApiResponse.ok(recoveryService.getEligibleTransactions(), Instant.now(clock)));
    }

    @PostMapping("/transactions/{id}/schedule")
    public ResponseEntity<ApiResponse<RecoveryActionResult>> scheduleRetry(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.ok(recoveryService.scheduleRetry(id), Instant.now(clock)));
    }

    @PostMapping("/transactions/{id}/recover")
    public ResponseEntity<ApiResponse<RecoveryActionResult>> recoverTransaction(
            @PathVariable UUID id,
            @RequestParam(required = false) SimulationScenario simulationScenario,
            @RequestParam(defaultValue = "false") boolean ignoreBackoffWindow) {
        RecoveryActionResult result =
                recoveryService.recoverTransaction(id, simulationScenario, ignoreBackoffWindow);
        return ResponseEntity.ok(ApiResponse.ok(result, Instant.now(clock)));
    }

    @PostMapping("/run")
    public ResponseEntity<ApiResponse<RecoveryCycleSummary>> runRecoveryCycle(
            @RequestParam(required = false) SimulationScenario simulationScenario) {
        return ResponseEntity.ok(
                ApiResponse.ok(recoveryService.runRecoveryCycle(simulationScenario), Instant.now(clock)));
    }

    @GetMapping("/transactions/{id}/retries")
    public ResponseEntity<ApiResponse<List<RetryAttemptResponse>>> getRetryAttempts(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.ok(recoveryService.getRetryAttempts(id), Instant.now(clock)));
    }

    @GetMapping("/dlq")
    public ResponseEntity<ApiResponse<List<DeadLetterResponse>>> listDeadLetterEntries(
            @RequestParam(required = false) DeadLetterStatus status) {
        return ResponseEntity.ok(
                ApiResponse.ok(recoveryService.listDeadLetterEntries(status), Instant.now(clock)));
    }

    @PostMapping("/dlq/{dlqId}/resolve")
    public ResponseEntity<ApiResponse<DeadLetterResponse>> resolveDeadLetterEntry(
            @PathVariable UUID dlqId,
            @Valid @RequestBody ResolveDeadLetterRequest request) {
        return ResponseEntity.ok(
                ApiResponse.ok(recoveryService.resolveDeadLetterEntry(dlqId, request), Instant.now(clock)));
    }

    @GetMapping("/circuit-breakers")
    public ResponseEntity<ApiResponse<List<CircuitBreakerSnapshot>>> getCircuitBreakers() {
        return ResponseEntity.ok(ApiResponse.ok(recoveryService.getCircuitBreakers(), Instant.now(clock)));
    }

    @PostMapping("/circuit-breakers/{providerCode}/reset")
    public ResponseEntity<ApiResponse<CircuitBreakerSnapshot>> resetCircuitBreaker(
            @PathVariable String providerCode) {
        return ResponseEntity.ok(
                ApiResponse.ok(recoveryService.resetCircuitBreaker(providerCode), Instant.now(clock)));
    }
}
