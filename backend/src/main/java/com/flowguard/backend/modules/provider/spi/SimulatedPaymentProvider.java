package com.flowguard.backend.modules.provider.spi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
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
                    request.transactionId(),
                    ProviderOutcome.SUCCESS,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    200,
                    "SIM_SETTLED",
                    "Simulated payment settled successfully",
                    baseLatency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case FAILURE -> recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.FAILURE,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    422,
                    "SIM_DECLINED",
                    "Simulated payment declined by issuer",
                    baseLatency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case PENDING -> recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.PENDING,
                    ProviderOutcome.PENDING,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated payment accepted for asynchronous settlement",
                    baseLatency + 50L,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case TIMEOUT -> recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.TIMEOUT,
                    ProviderOutcome.PENDING,
                    null,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated gateway timeout; downstream settlement state unknown",
                    Math.max(3000L, baseLatency * 10L),
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case TIMEOUT_THEN_SUCCESS -> recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.TIMEOUT,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated gateway timeout after provider accepted settlement",
                    Math.max(3000L, baseLatency * 10L),
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case TIMEOUT_THEN_FAILURE -> recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.TIMEOUT,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated gateway timeout; provider internally rejected payment",
                    Math.max(3000L, baseLatency * 10L),
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case PENDING_THEN_SUCCESS -> recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.PENDING,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated payment pending; settlement queued on provider",
                    baseLatency + 75L,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
            case PENDING_THEN_FAILURE -> recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.PENDING,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated payment pending; downstream validation will fail",
                    baseLatency + 75L,
                    request.providerCode(),
                    request.referenceCode(),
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
                    request.transactionId(),
                    ProviderOutcome.FAILURE,
                    ProviderOutcome.FAILURE,
                    providerRef,
                    422,
                    "SIM_DECLINED",
                    "Simulated probabilistic failure",
                    effectiveLatency,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
        }
        if (roll < timeoutThreshold) {
            // Simulate realistic ambiguity: 50% of timeouts actually settled downstream!
            ProviderOutcome hiddenOutcome = randomDoubleSupplier.getAsDouble() < 0.5
                    ? ProviderOutcome.SUCCESS
                    : ProviderOutcome.FAILURE;
            return recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.TIMEOUT,
                    hiddenOutcome,
                    providerRef,
                    504,
                    "SIM_GATEWAY_TIMEOUT",
                    "Simulated probabilistic gateway timeout; verify status before retrying",
                    Math.max(3000L, effectiveLatency * 10L),
                    request.providerCode(),
                    request.referenceCode(),
                    now);
        }
        if (roll < pendingThreshold) {
            return recordAndReturn(
                    request.transactionId(),
                    ProviderOutcome.PENDING,
                    ProviderOutcome.SUCCESS,
                    providerRef,
                    202,
                    "SIM_PENDING",
                    "Simulated degraded provider returned asynchronous pending state",
                    effectiveLatency + 100L,
                    request.providerCode(),
                    request.referenceCode(),
                    now);
        }
        return recordAndReturn(
                request.transactionId(),
                ProviderOutcome.SUCCESS,
                ProviderOutcome.SUCCESS,
                providerRef,
                200,
                "SIM_SETTLED",
                "Simulated payment settled successfully",
                effectiveLatency,
                request.providerCode(),
                request.referenceCode(),
                now);
    }

    private ProviderExecutionResult recordAndReturn(
            UUID transactionId,
            ProviderOutcome reportedOutcome,
            ProviderOutcome authoritativeOutcome,
            String providerRef,
            int httpStatusCode,
            String responseCode,
            String responseMessage,
            long latencyMs,
            String providerCode,
            String referenceCode,
            Instant now) {
        if (transactionId != null) {
            simulatedLedger.put(
                    transactionId,
                    new SimulatedLedgerEntry(authoritativeOutcome, providerRef, now));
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
                providerCode,
                referenceCode,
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

    private record SimulatedLedgerEntry(
            ProviderOutcome authoritativeOutcome,
            String providerReference,
            Instant recordedAt) {
    }
}
