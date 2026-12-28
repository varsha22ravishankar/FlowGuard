package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AiServiceStatusResponse(
        boolean enabled,
        boolean available,
        String baseUrl,
        String service,
        String version,
        String modelVersion,
        String algorithm,
        boolean advisoryOnly,
        List<String> transactionFeatures,
        List<String> providerFeatures,
        EvaluationMetricsSnapshot transactionMetrics,
        EvaluationMetricsSnapshot providerMetrics,
        List<String> limitations,
        String message) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EvaluationMetricsSnapshot(
            @JsonAlias("dataset_type") String datasetType,
            @JsonAlias("training_samples") int trainingSamples,
            @JsonAlias("holdout_normal_samples") int holdoutNormalSamples,
            @JsonAlias("holdout_anomaly_samples") int holdoutAnomalySamples,
            double precision,
            double recall,
            @JsonAlias("f1_score") double f1Score,
            @JsonAlias("roc_auc") double rocAuc,
            @JsonAlias("pr_auc") double prAuc,
            @JsonAlias("true_positives") int truePositives,
            @JsonAlias("false_positives") int falsePositives,
            @JsonAlias("true_negatives") int trueNegatives,
            @JsonAlias("false_negatives") int falseNegatives,
            double threshold) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RawModelInfo(
            String service,
            String version,
            @JsonAlias("model_version") String modelVersion,
            String algorithm,
            @JsonAlias("transaction_features") List<String> transactionFeatures,
            @JsonAlias("provider_features") List<String> providerFeatures,
            @JsonAlias("advisory_only") boolean advisoryOnly,
            @JsonAlias("transaction_metrics") EvaluationMetricsSnapshot transactionMetrics,
            @JsonAlias("provider_metrics") EvaluationMetricsSnapshot providerMetrics,
            List<String> limitations,
            @JsonAlias("baseline_stats") Map<String, Map<String, Double>> baselineStats) {}
}
