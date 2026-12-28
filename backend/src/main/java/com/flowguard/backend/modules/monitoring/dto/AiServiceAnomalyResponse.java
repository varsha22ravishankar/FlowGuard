package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AiServiceAnomalyResponse(
        boolean anomalous,
        @JsonAlias("anomaly_score") BigDecimal anomalyScore,
        BigDecimal threshold,
        String severity,
        @JsonAlias("alert_type") String alertType,
        String summary,
        List<AiFeatureExplanation> explanations,
        @JsonAlias("model_version") String modelVersion,
        @JsonAlias("advisory_only") boolean advisoryOnly,
        @JsonAlias("decision_authority") String decisionAuthority,
        @JsonAlias("analyzed_at") Instant analyzedAt,
        @JsonAlias("subject_id") String subjectId,
        @JsonAlias("provider_code") String providerCode) {}
