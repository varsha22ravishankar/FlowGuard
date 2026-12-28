package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.AnomalySeverity;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Backend response returned to the FlowGuard console when running an AI anomaly check
 * on a transaction or payment provider.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AiAnomalyAnalysisResult(
        String subjectType,
        String subjectId,
        String providerCode,
        boolean aiServiceAvailable,
        boolean anomalous,
        BigDecimal anomalyScore,
        BigDecimal threshold,
        AnomalySeverity severity,
        String alertType,
        String summary,
        boolean advisoryOnly,
        boolean transactionStatusUnchanged,
        boolean alertCreated,
        UUID alertId,
        String modelVersion,
        List<AiFeatureExplanation> explanations,
        Map<String, Object> extractedFeatures,
        Instant analyzedAt,
        String fallbackReason) {}
