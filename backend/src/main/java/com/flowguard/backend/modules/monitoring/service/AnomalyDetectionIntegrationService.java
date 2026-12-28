package com.flowguard.backend.modules.monitoring.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.monitoring.client.AiAnomalyClient;
import com.flowguard.backend.modules.monitoring.client.AiServiceUnavailableException;
import com.flowguard.backend.modules.monitoring.config.AiServiceProperties;
import com.flowguard.backend.modules.monitoring.dto.AiAnomalyAnalysisResult;
import com.flowguard.backend.modules.monitoring.dto.AiFeatureExplanation;
import com.flowguard.backend.modules.monitoring.dto.AiProviderMetricsPayload;
import com.flowguard.backend.modules.monitoring.dto.AiServiceAnomalyResponse;
import com.flowguard.backend.modules.monitoring.dto.AiServiceStatusResponse;
import com.flowguard.backend.modules.monitoring.dto.AiTransactionFeaturePayload;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import com.flowguard.backend.modules.monitoring.repository.AnomalyAlertRepository;
import com.flowguard.backend.modules.provider.dto.ProviderHealthResponse;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.repository.ProviderResponseRepository;
import com.flowguard.backend.modules.provider.service.ProviderManagementService;
import com.flowguard.backend.modules.recovery.repository.RetryAttemptRepository;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import com.flowguard.backend.modules.transaction.service.TransactionEventService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Integrates the Python FastAPI + Scikit-learn anomaly detection microservice with
 * FlowGuard's PostgreSQL telemetry, alerts, event timeline, and audit trail.
 *
 * <p><strong>Strict Governance Boundary:</strong> This service is strictly advisory and
 * read-only with respect to payment state. It NEVER calls {@code Transaction.transitionTo(...)}
 * or alters whether a payment succeeded or failed.</p>
 */
@Service
public class AnomalyDetectionIntegrationService {

    private static final Logger log = LoggerFactory.getLogger(AnomalyDetectionIntegrationService.class);
    private static final String AI_ACTOR = "AI_ANOMALY_ENGINE";

    private final AiAnomalyClient aiAnomalyClient;
    private final AiServiceProperties aiServiceProperties;
    private final TransactionRepository transactionRepository;
    private final PaymentProviderRepository paymentProviderRepository;
    private final ProviderResponseRepository providerResponseRepository;
    private final RetryAttemptRepository retryAttemptRepository;
    private final ProviderManagementService providerManagementService;
    private final AnomalyAlertRepository anomalyAlertRepository;
    private final TransactionEventService transactionEventService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AnomalyDetectionIntegrationService(
            AiAnomalyClient aiAnomalyClient,
            AiServiceProperties aiServiceProperties,
            TransactionRepository transactionRepository,
            PaymentProviderRepository paymentProviderRepository,
            ProviderResponseRepository providerResponseRepository,
            RetryAttemptRepository retryAttemptRepository,
            ProviderManagementService providerManagementService,
            AnomalyAlertRepository anomalyAlertRepository,
            TransactionEventService transactionEventService,
            AuditLogService auditLogService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.aiAnomalyClient = aiAnomalyClient;
        this.aiServiceProperties = aiServiceProperties;
        this.transactionRepository = transactionRepository;
        this.paymentProviderRepository = paymentProviderRepository;
        this.providerResponseRepository = providerResponseRepository;
        this.retryAttemptRepository = retryAttemptRepository;
        this.providerManagementService = providerManagementService;
        this.anomalyAlertRepository = anomalyAlertRepository;
        this.transactionEventService = transactionEventService;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public AiServiceStatusResponse getAiServiceStatus() {
        if (!aiServiceProperties.isEnabled()) {
            return new AiServiceStatusResponse(
                    false,
                    false,
                    aiServiceProperties.getBaseUrl(),
                    null,
                    null,
                    null,
                    null,
                    true,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "AI anomaly integration is disabled via AI_SERVICE_ENABLED=false.");
        }

        try {
            AiServiceStatusResponse.RawModelInfo info = aiAnomalyClient.getModelInfo();
            return new AiServiceStatusResponse(
                    true,
                    true,
                    aiServiceProperties.getBaseUrl(),
                    info.service(),
                    info.version(),
                    info.modelVersion(),
                    info.algorithm(),
                    info.advisoryOnly(),
                    info.transactionFeatures(),
                    info.providerFeatures(),
                    info.transactionMetrics(),
                    info.providerMetrics(),
                    info.limitations(),
                    "AI anomaly service online (advisory observability only).");
        } catch (AiServiceUnavailableException ex) {
            log.warn("AI anomaly service status check failed: {}", ex.getMessage());
            return new AiServiceStatusResponse(
                    true,
                    false,
                    aiServiceProperties.getBaseUrl(),
                    null,
                    null,
                    null,
                    null,
                    true,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "AI anomaly service currently unreachable. Core payment processing is unaffected.");
        }
    }

    @Transactional
    public AiAnomalyAnalysisResult analyzeTransaction(UUID transactionId) {
        Transaction tx = transactionRepository.findWithProviderById(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", transactionId));
        PaymentProvider provider = tx.getPaymentProvider();
        Instant now = Instant.now(clock);
        String correlationId = resolveCorrelationId(tx.getCorrelationId());

        AiTransactionFeaturePayload featurePayload = buildTransactionFeaturePayload(tx, provider, now);
        Map<String, Object> extractedFeatures = toFeatureMap(featurePayload);

        AiServiceAnomalyResponse aiResponse;
        try {
            aiResponse = aiAnomalyClient.analyzeTransaction(featurePayload);
        } catch (AiServiceUnavailableException ex) {
            log.warn("AI analysis unavailable for transaction {}: {}", transactionId, ex.getMessage());
            auditLogService.record(
                    AI_ACTOR,
                    "AI_ANALYSIS_UNAVAILABLE",
                    "Transaction",
                    tx.getId(),
                    correlationId,
                    Map.of("reason", ex.getMessage(), "statusUnchanged", tx.getStatus().name()),
                    now);
            return new AiAnomalyAnalysisResult(
                    "TRANSACTION",
                    tx.getId().toString(),
                    provider.getCode(),
                    false,
                    false,
                    BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                    aiServiceProperties.getAnomalyThreshold(),
                    AnomalySeverity.LOW,
                    "AI_SERVICE_UNAVAILABLE",
                    "AI anomaly service is currently unavailable; transaction status remains untouched ("
                            + tx.getStatus().name()
                            + ").",
                    true,
                    true,
                    false,
                    null,
                    null,
                    List.of(),
                    extractedFeatures,
                    now,
                    ex.getMessage());
        }

        BigDecimal score = clampScore(aiResponse.anomalyScore());
        BigDecimal threshold = aiResponse.threshold() != null
                ? clampScore(aiResponse.threshold())
                : aiServiceProperties.getAnomalyThreshold();
        boolean anomalous = aiResponse.anomalous() || score.compareTo(threshold) >= 0;
        AnomalySeverity severity = parseSeverity(aiResponse.severity(), score);
        String alertType = normalizeAlertType(aiResponse.alertType(), anomalous ? "AI_TRANSACTION_ANOMALY" : "NORMAL_BEHAVIOR");
        String summary = truncateSummary(aiResponse.summary());
        List<AiFeatureExplanation> explanations = aiResponse.explanations() != null
                ? aiResponse.explanations()
                : List.of();
        Instant analyzedAt = aiResponse.analyzedAt() != null ? aiResponse.analyzedAt() : now;

        UUID createdAlertId = null;
        if (anomalous) {
            Map<String, Object> alertMetadata = new LinkedHashMap<>();
            alertMetadata.put("source", "AI_ANOMALY_SERVICE");
            alertMetadata.put("modelVersion", aiResponse.modelVersion());
            alertMetadata.put("advisoryOnly", true);
            alertMetadata.put("decisionAuthority", "OBSERVABILITY_ONLY_DO_NOT_MUTATE_PAYMENT_STATUS");
            alertMetadata.put("threshold", threshold);
            alertMetadata.put("transactionStatusAtAnalysis", tx.getStatus().name());
            alertMetadata.put("extractedFeatures", extractedFeatures);
            alertMetadata.put("explanations", explanations);

            AnomalyAlert savedAlert = anomalyAlertRepository.save(new AnomalyAlert(
                    tx,
                    provider,
                    alertType,
                    severity,
                    AnomalyAlertStatus.OPEN,
                    score,
                    summary,
                    serializeJson(alertMetadata),
                    analyzedAt));
            createdAlertId = savedAlert.getId();

            // Record ANOMALY_DETECTED event while keeping fromStatus == toStatus so AI NEVER alters payment status
            Map<String, Object> eventMeta = new LinkedHashMap<>();
            eventMeta.put("alertId", savedAlert.getId().toString());
            eventMeta.put("alertType", alertType);
            eventMeta.put("anomalyScore", score);
            eventMeta.put("severity", severity.name());
            eventMeta.put("modelVersion", aiResponse.modelVersion());
            eventMeta.put("advisoryOnly", true);

            transactionEventService.recordEvent(
                    tx,
                    EventType.ANOMALY_DETECTED,
                    tx.getStatus(),
                    tx.getStatus(),
                    correlationId,
                    AI_ACTOR,
                    summary,
                    eventMeta,
                    analyzedAt);

            auditLogService.record(
                    AI_ACTOR,
                    "AI_ANOMALY_DETECTED",
                    "AnomalyAlert",
                    savedAlert.getId(),
                    correlationId,
                    Map.of(
                            "transactionId", tx.getId().toString(),
                            "alertType", alertType,
                            "severity", severity.name(),
                            "score", score.toPlainString(),
                            "transactionStatusUnchanged", tx.getStatus().name()),
                    analyzedAt);
        } else {
            auditLogService.record(
                    AI_ACTOR,
                    "AI_ANOMALY_SCORED_NORMAL",
                    "Transaction",
                    tx.getId(),
                    correlationId,
                    Map.of(
                            "score", score.toPlainString(),
                            "modelVersion", aiResponse.modelVersion() != null ? aiResponse.modelVersion() : "unknown",
                            "transactionStatusUnchanged", tx.getStatus().name()),
                    analyzedAt);
        }

        return new AiAnomalyAnalysisResult(
                "TRANSACTION",
                tx.getId().toString(),
                provider.getCode(),
                true,
                anomalous,
                score,
                threshold,
                severity,
                alertType,
                summary,
                true,
                true,
                createdAlertId != null,
                createdAlertId,
                aiResponse.modelVersion(),
                explanations,
                extractedFeatures,
                analyzedAt,
                null);
    }

    @Transactional
    public AiAnomalyAnalysisResult analyzeProvider(String providerCode) {
        String normalizedCode = providerCode.trim();
        PaymentProvider provider = paymentProviderRepository.findByCode(normalizedCode)
                .orElseThrow(() -> new ResourceNotFoundException("PaymentProvider", normalizedCode));
        ProviderHealthResponse health = providerManagementService.getProviderHealth(normalizedCode);
        Instant now = Instant.now(clock);
        String correlationId = resolveCorrelationId(null);

        double failureFreq = health.totalRequests() > 0
                ? (double) health.failureCount() / health.totalRequests()
                : provider.getFailureRate().doubleValue();
        double timeoutFreq = health.totalRequests() > 0
                ? (double) health.timeoutCount() / health.totalRequests()
                : provider.getTimeoutRate().doubleValue();
        double avgResponseMs = health.averageLatencyMs() != null
                ? health.averageLatencyMs()
                : (double) provider.getBaseLatencyMs();

        AiProviderMetricsPayload payload = new AiProviderMetricsPayload(
                provider.getCode(),
                clampUnit(failureFreq),
                clampUnit(timeoutFreq),
                Math.max(0.0, avgResponseMs),
                Math.max(1.0, (double) provider.getBaseLatencyMs()),
                health.consecutiveFailures(),
                health.totalRequests());

        Map<String, Object> extractedFeatures = new LinkedHashMap<>();
        extractedFeatures.put("failureFrequency", round4(payload.failureFrequency()));
        extractedFeatures.put("timeoutFrequency", round4(payload.timeoutFrequency()));
        extractedFeatures.put("averageResponseTimeMs", round2(payload.averageResponseTimeMs()));
        extractedFeatures.put("baseLatencyMs", round2(payload.baseLatencyMs()));
        extractedFeatures.put("consecutiveFailures", payload.consecutiveFailures());
        extractedFeatures.put("totalRequests", payload.totalRequests());

        AiServiceAnomalyResponse aiResponse;
        try {
            aiResponse = aiAnomalyClient.analyzeProvider(payload);
        } catch (AiServiceUnavailableException ex) {
            log.warn("AI provider analysis unavailable for {}: {}", normalizedCode, ex.getMessage());
            return new AiAnomalyAnalysisResult(
                    "PROVIDER",
                    provider.getCode(),
                    provider.getCode(),
                    false,
                    false,
                    BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP),
                    aiServiceProperties.getAnomalyThreshold(),
                    AnomalySeverity.LOW,
                    "AI_SERVICE_UNAVAILABLE",
                    "AI anomaly service is currently unavailable; provider operational state is unchanged.",
                    true,
                    true,
                    false,
                    null,
                    null,
                    List.of(),
                    extractedFeatures,
                    now,
                    ex.getMessage());
        }

        BigDecimal score = clampScore(aiResponse.anomalyScore());
        BigDecimal threshold = aiResponse.threshold() != null
                ? clampScore(aiResponse.threshold())
                : aiServiceProperties.getAnomalyThreshold();
        boolean anomalous = aiResponse.anomalous() || score.compareTo(threshold) >= 0;
        AnomalySeverity severity = parseSeverity(aiResponse.severity(), score);
        String alertType = normalizeAlertType(
                aiResponse.alertType(), anomalous ? "ABNORMAL_PROVIDER_FAILURE_PATTERN" : "PROVIDER_HEALTHY_BEHAVIOR");
        String summary = truncateSummary(aiResponse.summary());
        List<AiFeatureExplanation> explanations = aiResponse.explanations() != null
                ? aiResponse.explanations()
                : List.of();
        Instant analyzedAt = aiResponse.analyzedAt() != null ? aiResponse.analyzedAt() : now;

        UUID createdAlertId = null;
        if (anomalous) {
            Map<String, Object> alertMetadata = new LinkedHashMap<>();
            alertMetadata.put("source", "AI_ANOMALY_SERVICE");
            alertMetadata.put("modelVersion", aiResponse.modelVersion());
            alertMetadata.put("advisoryOnly", true);
            alertMetadata.put("decisionAuthority", "OBSERVABILITY_ONLY_DO_NOT_MUTATE_PAYMENT_STATUS");
            alertMetadata.put("threshold", threshold);
            alertMetadata.put("extractedFeatures", extractedFeatures);
            alertMetadata.put("explanations", explanations);

            AnomalyAlert savedAlert = anomalyAlertRepository.save(new AnomalyAlert(
                    null,
                    provider,
                    alertType,
                    severity,
                    AnomalyAlertStatus.OPEN,
                    score,
                    summary,
                    serializeJson(alertMetadata),
                    analyzedAt));
            createdAlertId = savedAlert.getId();

            auditLogService.record(
                    AI_ACTOR,
                    "AI_PROVIDER_ANOMALY_DETECTED",
                    "AnomalyAlert",
                    savedAlert.getId(),
                    correlationId,
                    Map.of(
                            "providerCode", provider.getCode(),
                            "alertType", alertType,
                            "severity", severity.name(),
                            "score", score.toPlainString()),
                    analyzedAt);
        }

        return new AiAnomalyAnalysisResult(
                "PROVIDER",
                provider.getCode(),
                provider.getCode(),
                true,
                anomalous,
                score,
                threshold,
                severity,
                alertType,
                summary,
                true,
                true,
                createdAlertId != null,
                createdAlertId,
                aiResponse.modelVersion(),
                explanations,
                extractedFeatures,
                analyzedAt,
                null);
    }

    private AiTransactionFeaturePayload buildTransactionFeaturePayload(
            Transaction tx, PaymentProvider provider, Instant now) {

        List<ProviderResponse> txResponses =
                providerResponseRepository.findByTransactionIdOrderByReceivedAtAsc(tx.getId());

        double providerResponseTimeMs;
        if (!txResponses.isEmpty()) {
            providerResponseTimeMs = txResponses.stream()
                    .mapToLong(ProviderResponse::getLatencyMs)
                    .average()
                    .orElse(provider.getBaseLatencyMs());
        } else {
            Double providerAvg = providerResponseRepository.findAverageLatencyByProviderId(provider.getId());
            providerResponseTimeMs = providerAvg != null ? providerAvg : provider.getBaseLatencyMs();
        }

        double processingDurationMs;
        if (tx.getCompletedAt() != null && tx.getCreatedAt() != null) {
            processingDurationMs = Math.max(
                    0.0, Duration.between(tx.getCreatedAt(), tx.getCompletedAt()).toMillis());
        } else if (!txResponses.isEmpty()) {
            processingDurationMs = txResponses.stream().mapToLong(ProviderResponse::getLatencyMs).sum();
        } else if (tx.getCreatedAt() != null) {
            processingDurationMs = Math.max(0.0, Duration.between(tx.getCreatedAt(), now).toMillis());
        } else {
            processingDurationMs = providerResponseTimeMs;
        }
        // Ensure processing duration is at least the observed provider response latency
        processingDurationMs = Math.max(processingDurationMs, providerResponseTimeMs);

        int retryCount = Math.max(
                tx.getRetryCount(),
                retryAttemptRepository.findMaxAttemptNumberByTransactionId(tx.getId()));

        long totalProviderCalls = providerResponseRepository.countByPaymentProviderId(provider.getId());
        double providerFailureFreq;
        double providerTimeoutFreq;
        if (totalProviderCalls > 0) {
            long failures = providerResponseRepository.countByPaymentProviderIdAndOutcome(
                    provider.getId(), ProviderOutcome.FAILURE);
            long timeouts = providerResponseRepository.countByPaymentProviderIdAndOutcome(
                    provider.getId(), ProviderOutcome.TIMEOUT);
            providerFailureFreq = (double) failures / totalProviderCalls;
            providerTimeoutFreq = (double) timeouts / totalProviderCalls;
        } else {
            providerFailureFreq = provider.getFailureRate().doubleValue();
            providerTimeoutFreq = provider.getTimeoutRate().doubleValue();
        }

        return new AiTransactionFeaturePayload(
                tx.getId().toString(),
                tx.getReferenceCode(),
                provider.getCode(),
                tx.getAmount(),
                tx.getCurrency(),
                round2(processingDurationMs),
                retryCount,
                round4(clampUnit(providerFailureFreq)),
                round2(providerResponseTimeMs),
                round4(clampUnit(providerTimeoutFreq)),
                tx.getStatus().name());
    }

    private Map<String, Object> toFeatureMap(AiTransactionFeaturePayload payload) {
        Map<String, Object> features = new LinkedHashMap<>();
        features.put("processingDurationMs", payload.processingDurationMs());
        features.put("retryCount", payload.retryCount());
        features.put("providerFailureFrequency", payload.providerFailureFrequency());
        features.put("providerResponseTimeMs", payload.providerResponseTimeMs());
        features.put("providerTimeoutFrequency", payload.providerTimeoutFrequency());
        features.put("amount", payload.amount());
        features.put("currency", payload.currency());
        return features;
    }

    private BigDecimal clampScore(BigDecimal raw) {
        if (raw == null) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        BigDecimal clamped = raw.max(BigDecimal.ZERO).min(BigDecimal.ONE);
        return clamped.setScale(4, RoundingMode.HALF_UP);
    }

    private double clampUnit(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private AnomalySeverity parseSeverity(String rawSeverity, BigDecimal score) {
        if (rawSeverity != null && !rawSeverity.isBlank()) {
            try {
                return AnomalySeverity.valueOf(rawSeverity.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // fall back to score-based mapping
            }
        }
        if (score.compareTo(new BigDecimal("0.90")) >= 0) {
            return AnomalySeverity.CRITICAL;
        }
        if (score.compareTo(new BigDecimal("0.78")) >= 0) {
            return AnomalySeverity.HIGH;
        }
        if (score.compareTo(new BigDecimal("0.65")) >= 0) {
            return AnomalySeverity.MEDIUM;
        }
        return AnomalySeverity.LOW;
    }

    private String normalizeAlertType(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    private String truncateSummary(String summary) {
        if (summary == null || summary.isBlank()) {
            return "AI anomaly detection completed.";
        }
        String trimmed = summary.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 497) + "..." : trimmed;
    }

    private String serializeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize AI anomaly metadata", ex);
        }
    }

    private String resolveCorrelationId(String fallback) {
        String cid = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (cid != null && !cid.isBlank()) {
            return cid;
        }
        return (fallback != null && !fallback.isBlank()) ? fallback : UUID.randomUUID().toString();
    }
}
