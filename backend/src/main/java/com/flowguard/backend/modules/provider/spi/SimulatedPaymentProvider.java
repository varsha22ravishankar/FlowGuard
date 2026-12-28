package com.flowguard.backend.modules.provider.spi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Default in-memory simulated {@link PaymentProvider} implementation.
 *
 * <p>Simulates {@code SUCCESS}, {@code FAILURE}, {@code TIMEOUT}, and {@code PENDING}
 * outcomes without connecting to any real bank, UPI network, or external gateway.
 * Maintains an internal simulated ledger per transaction so status verification queries
 * ({@link #checkTransactionStatus(ProviderStatusCheckRequest)}) reflect realistic
 * post-timeout and post-pending settlement outcomes.</p>
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class SimulatedPaymentProvider implements PaymentProvider {

    public static final String PROVIDER_TYPE = "SIMULATED_PAYMENT_RAIL";

    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final DoubleSupplier randomDoubleSupplier;
    private final Map<UUID, SimulatedLedgerEntry> simulatedLedger = new ConcurrentHashMap<>();

    @Autowired
    public SimulatedPaymentProvider(Clock clock, ObjectMapper objectMapper) {
        this(clock, objectMapper, () -> ThreadLocalRandom.current().nextDouble());
    }

    /** Package-private constructor for deterministic probabilistic testing. */
    SimulatedPaymentProvider(Clock clock, ObjectMapper objectMapper, DoubleSupplier randomDoubleSupplier) {
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.randomDoubleSupplier = randomDoubleSupplier;
    }

    @Override
    public String providerType() {
        return PROVIDER_TYPE;
    }

    @Override
    public boolean supports(String providerCode) {
        return providerCode != null && !providerCode.isBlank();
    }

    @Override
    public ProviderExecutionResult processPayment(ProviderPaymentRequest request) {
        Instant now = Instant.now(clock);
        SimulationScenario scenario = request.simulationScenario() != null
                ? request.simulationScenario()
                : SimulationScenario.AUTO;

        if (request.providerStatus() == ProviderStatus.DISABLED) {
            return buildResult(
                    ProviderOutcome.FAILURE,
                    null,
                    503,
                    "PROVIDER_DISABLED",
                    "Simulated provider is disabled",
                    Math.max(10L, request.baseLatencyMs()),
                    request.providerCode(),
                    request.referenceCode(),
                    now);
        }

        String providerRef = generateProviderReference(request.providerCode());
        long baseLatency = Math.max(1L, request.baseLatencyMs());

        return switch (scenario) {
            case SUCCESS -> recordAndReturn(
                    request,
                    ProviderOutcome.SUCCESS,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    200,
                    "SIM_SETTLED",
                    "Simulated payment settled successfully",
                    baseLatency,
                    now);
            case FAILURE -> recordAndReturn(
                    request,
                    ProviderOutcome.FAILURE,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    422,
                    "SIM_DECLINED",
                    "Simulated payment declined by issuer",
                    baseLatency,
                    now);
            case PENDING -> recordAndReturn(
                    request,
                    ProviderOutcome.PENDING,
                    ProviderOutcome.PENDING,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated payment accepted for asynchronous settlement",
                    baseLatency + 50L,
                    now);
            case TIMEOUT -> recordAndReturn(
                    request,
                    ProviderOutcome.TIMEOUT,
                    ProviderOutcome.PENDING,
                    null,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated gateway timeout; downstream settlement state unknown",
                    Math.max(3000L, baseLatency * 10L),
                    now);
            case TIMEOUT_THEN_SUCCESS -> recordAndReturn(
                    request,
                    ProviderOutcome.TIMEOUT,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated gateway timeout after provider accepted settlement",
                    Math.max(3000L, baseLatency * 10L),
                    now);
            case TIMEOUT_THEN_FAILURE -> recordAndReturn(
                    request,
                    ProviderOutcome.TIMEOUT,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated gateway timeout; provider internally rejected payment",
                    Math.max(3000L, baseLatency * 10L),
                    now);
            case PENDING_THEN_SUCCESS -> recordAndReturn(
                    request,
                    ProviderOutcome.PENDING,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated payment pending; settlement queued on provider",
                    baseLatency + 75L,
                    now);
            case PENDING_THEN_FAILURE -> recordAndReturn(
                    request,
                    ProviderOutcome.PENDING,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated payment pending; downstream validation will fail",
                    baseLatency + 75L,
                    now);
            case AUTO -> evaluateProbabilistic(request, providerRef, baseLatency, now);
        };
    }

    @Override
    public ProviderExecutionResult checkTransactionStatus(ProviderStatusCheckRequest request) {
        Instant now = Instant.now(clock);
        long latency = Math.max(15L, request.baseLatencyMs() / 2L);

        if (request.providerStatus() == ProviderStatus.DISABLED) {
            return buildResult(
                    ProviderOutcome.TIMEOUT,
                    request.providerReference(),
                    503,
                    "STATUS_CHECK_UNAVAILABLE",
                    "Provider is currently disabled; outcome remains unverified",
                    latency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
        }

        SimulatedLedgerEntry entry = simulatedLedger.get(request.transactionId());
        if (entry == null) {
            return buildResult(
                    ProviderOutcome.PENDING,
                    request.providerReference(),
                    202,
                    "SIM_STATUS_UNKNOWN",
                    "Transaction state not yet finalized on simulated provider",
                    latency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
        }

        return switch (entry.authoritativeOutcome()) {
            case SUCCESS -> buildResult(
                    ProviderOutcome.SUCCESS,
                    entry.providerReference(),
                    200,
                    "SIM_VERIFIED_SUCCESS",
                    "Verified settled on simulated provider ledger",
                    latency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case FAILURE -> buildResult(
                    ProviderOutcome.FAILURE,
                    entry.providerReference(),
                    200,
                    "SIM_VERIFIED_FAILURE",
                    "Verified failed/not-debited on simulated provider ledger",
                    latency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case PENDING, TIMEOUT -> buildResult(
                    ProviderOutcome.PENDING,
                    entry.providerReference(),
                    202,
                    "SIM_STILL_PENDING",
                    "Simulated provider reports transaction is still in progress",
                    latency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
        };
    }

    @Override
    public List<ProviderLedgerRecord> fetchTransactionRecords(String providerCode, Instant from, Instant to) {
        return simulatedLedger.values().stream()
                .filter(entry -> providerCode == null || providerCode.isBlank()
                        || providerCode.equalsIgnoreCase(entry.providerCode()))
                .filter(entry -> from == null || !entry.recordedAt().isBefore(from))
                .filter(entry -> to == null || !entry.recordedAt().isAfter(to))
                .sorted(Comparator.comparing(SimulatedLedgerEntry::recordedAt))
                .map(entry -> new ProviderLedgerRecord(
                        entry.transactionId(),
                        entry.referenceCode(),
                        entry.providerCode(),
                        entry.providerReference(),
                        entry.amount(),
                        entry.currency(),
                        toTransactionStatus(entry.authoritativeOutcome()),
                        entry.recordedAt()))
                .toList();
    }

    /**
     * Simulation hook allowing tests or demonstration fixtures to inject or mutate
     * simulated provider settlement records (for example, simulating amount/status
     * mismatches or orphan provider-only records).
     */
    public void upsertSimulatedLedgerRecord(ProviderLedgerRecord record) {
        UUID key = record.transactionId() != null ? record.transactionId() : UUID.randomUUID();
        simulatedLedger.put(
                key,
                new SimulatedLedgerEntry(
                        key,
                        record.referenceCode(),
                        record.providerCode(),
                        toProviderOutcome(record.status()),
                        record.providerReference(),
                        record.amount(),
                        record.currency(),
                        record.recordedAt() != null ? record.recordedAt() : Instant.now(clock)));
    }

    /** Simulation hook to simulate a record missing from the provider's settlement ledger. */
    public void removeSimulatedLedgerRecord(UUID transactionId) {
        if (transactionId != null) {
            simulatedLedger.remove(transactionId);
        }
    }

    public void clearSimulatedLedgerForProvider(String providerCode) {
        if (providerCode == null) {
            return;
        }
        simulatedLedger.entrySet().removeIf(e -> providerCode.equalsIgnoreCase(e.getValue().providerCode()));
    }

    @Override
    public ProviderHealthCheckResult checkHealth(
            String providerCode, ProviderStatus configuredStatus, boolean active) {
        Instant now = Instant.now(clock);
        if (!active || configuredStatus == ProviderStatus.DISABLED) {
            return new ProviderHealthCheckResult(
                    providerCode, PROVIDER_TYPE, "DOWN", true, now, "Provider is disabled or inactive");
        }
        if (configuredStatus == ProviderStatus.DEGRADED) {
            return new ProviderHealthCheckResult(
                    providerCode,
                    PROVIDER_TYPE,
                    "DEGRADED",
                    true,
                    now,
                    "Simulated provider operating in degraded latency/reliability mode");
        }
        return new ProviderHealthCheckResult(
                providerCode, PROVIDER_TYPE, "UP", true, now, "Simulated provider healthy and accepting requests");
    }

    private ProviderExecutionResult evaluateProbabilistic(
            ProviderPaymentRequest request, String providerRef, long baseLatency, Instant now) {
        double roll = randomDoubleSupplier.getAsDouble();
        double failureThreshold = toDouble(request.failureRate());
        double timeoutThreshold = failureThreshold + toDouble(request.timeoutRate());
        double pendingThreshold = request.providerStatus() == ProviderStatus.DEGRADED
                ? Math.min(1.0, timeoutThreshold + 0.15)
                : timeoutThreshold;
        long effectiveLatency = request.providerStatus() == ProviderStatus.DEGRADED
                ? baseLatency * 3L
                : baseLatency;

        if (roll < failureThreshold) {
            return recordAndReturn(
                    request,
                    ProviderOutcome.FAILURE,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    422,
                    "SIM_DECLINED",
                    "Simulated probabilistic failure",
                    effectiveLatency,
                    now);
        }
        if (roll < timeoutThreshold) {
            // Simulate realistic ambiguity: 50% of timeouts actually settled downstream!
            ProviderOutcome hiddenOutcome = randomDoubleSupplier.getAsDouble() < 0.5
                    ? ProviderOutcome.SUCCESS
                    : ProviderOutcome.FAILURE;
            return recordAndReturn(
                    request,
                    ProviderOutcome.TIMEOUT,
                    hiddenOutcome,
                    providerRef,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated probabilistic gateway timeout; verify status before retrying",
                    Math.max(3000L, effectiveLatency * 10L),
                    now);
        }
        if (roll < pendingThreshold) {
            return recordAndReturn(
                    request,
                    ProviderOutcome.PENDING,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated degraded provider returned asynchronous pending state",
                    effectiveLatency + 100L,
                    now);
        }
        return recordAndReturn(
                request,
                ProviderOutcome.SUCCESS,
                ProviderOutcome.SUCCESS,
                providerRef,
                200,
                "SIM_SETTLED",
                "Simulated payment settled successfully",
                effectiveLatency,
                now);
    }

    private ProviderExecutionResult recordAndReturn(
            ProviderPaymentRequest request,
            ProviderOutcome reportedOutcome,
            ProviderOutcome authoritativeOutcome,
            String providerRef,
            int httpStatusCode,
            String responseCode,
            String responseMessage,
            long latencyMs,
            Instant now) {
        if (request.transactionId() != null) {
            simulatedLedger.put(
                    request.transactionId(),
                    new SimulatedLedgerEntry(
                            request.transactionId(),
                            request.referenceCode(),
                            request.providerCode(),
                            authoritativeOutcome,
                            providerRef,
                            request.amount(),
                            request.currency(),
                            now));
        }
        // On TIMEOUT, the caller never received the providerReference over the wire
        String wireReference = (reportedOutcome == ProviderOutcome.TIMEOUT) ? null : providerRef;
        return buildResult(
                reportedOutcome,
                wireReference,
                httpStatusCode,
                responseCode,
                responseMessage,
                latencyMs,
                request.providerCode(),
                request.referenceCode(),
                now);
    }

    private ProviderExecutionResult buildResult(
            ProviderOutcome outcome,
            String providerReference,
            int httpStatusCode,
            String responseCode,
            String responseMessage,
            long latencyMs,
            String providerCode,
            String referenceCode,
            Instant now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("simulated", true);
        payload.put("providerType", PROVIDER_TYPE);
        payload.put("providerCode", providerCode);
        payload.put("transactionRef", referenceCode);
        payload.put("outcome", outcome.name());
        payload.put("responseCode", responseCode);
        payload.put("message", responseMessage);
        if (providerReference != null) {
            payload.put("providerReference", providerReference);
        }
        payload.put("latencyMs", latencyMs);
        payload.put("timestamp", now.toString());

        String rawPayload;
        try {
            rawPayload = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            rawPayload = "{\"outcome\":\"" + outcome.name() + "\"}";
        }

        return new ProviderExecutionResult(
                outcome,
                providerReference,
                httpStatusCode,
                responseCode,
                responseMessage,
                latencyMs,
                rawPayload,
                now);
    }

    private String generateProviderReference(String providerCode) {
        String prefix = providerCode.replaceAll("[^A-Za-z0-9]", "").toUpperCase();
        String shortPrefix = prefix.length() > 8 ? prefix.substring(0, 8) : prefix;
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        return "SIM-" + shortPrefix + "-" + suffix;
    }

    private double toDouble(BigDecimal value) {
        return value != null ? value.doubleValue() : 0.0;
    }

    private TransactionStatus toTransactionStatus(ProviderOutcome outcome) {
        return switch (outcome) {
            case SUCCESS -> TransactionStatus.SUCCESS;
            case FAILURE -> TransactionStatus.FAILED;
            case PENDING, TIMEOUT -> TransactionStatus.PENDING;
        };
    }

    private ProviderOutcome toProviderOutcome(TransactionStatus status) {
        if (status == TransactionStatus.SUCCESS) {
            return ProviderOutcome.SUCCESS;
        }
        if (status == TransactionStatus.FAILED) {
            return ProviderOutcome.FAILURE;
        }
        return ProviderOutcome.PENDING;
    }

    private record SimulatedLedgerEntry(
            UUID transactionId,
            String referenceCode,
            String providerCode,
            ProviderOutcome authoritativeOutcome,
            String providerReference,
            BigDecimal amount,
            String currency,
            Instant recordedAt) {
    }
}
