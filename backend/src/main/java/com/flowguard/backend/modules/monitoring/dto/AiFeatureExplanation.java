package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AiFeatureExplanation(
        String feature,
        @JsonAlias("observed_value") double observedValue,
        @JsonAlias("baseline_mean") double baselineMean,
        @JsonAlias("z_score") double zScore,
        double contribution,
        String reason) {}
