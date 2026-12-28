package com.flowguard.backend.modules.monitoring.client;

import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.monitoring.config.AiServiceProperties;
import com.flowguard.backend.modules.monitoring.dto.AiProviderMetricsPayload;
import com.flowguard.backend.modules.monitoring.dto.AiServiceAnomalyResponse;
import com.flowguard.backend.modules.monitoring.dto.AiServiceStatusResponse;
import com.flowguard.backend.modules.monitoring.dto.AiTransactionFeaturePayload;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * HTTP client communicating with the Python FastAPI + Scikit-learn anomaly detection service.
 */
@Component
public class AiAnomalyClient {

    private final RestClient restClient;
    private final AiServiceProperties properties;

    public AiAnomalyClient(
            @Qualifier("aiRestClient") RestClient restClient,
            AiServiceProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    public AiServiceAnomalyResponse analyzeTransaction(AiTransactionFeaturePayload payload) {
        ensureEnabled();
        try {
            AiServiceAnomalyResponse response = restClient.post()
                    .uri("/api/v1/anomalies/analyze-transaction")
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> applyCorrelationHeader(h))
                    .body(payload)
                    .retrieve()
                    .body(AiServiceAnomalyResponse.class);
            if (response == null) {
                throw new AiServiceUnavailableException("AI service returned an empty anomaly response");
            }
            return response;
        } catch (RestClientException ex) {
            throw new AiServiceUnavailableException(
                    "Failed to reach AI anomaly service at " + properties.getBaseUrl() + ": " + ex.getMessage(),
                    ex);
        }
    }

    public AiServiceAnomalyResponse analyzeProvider(AiProviderMetricsPayload payload) {
        ensureEnabled();
        try {
            AiServiceAnomalyResponse response = restClient.post()
                    .uri("/api/v1/anomalies/analyze-provider")
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> applyCorrelationHeader(h))
                    .body(payload)
                    .retrieve()
                    .body(AiServiceAnomalyResponse.class);
            if (response == null) {
                throw new AiServiceUnavailableException("AI service returned an empty provider response");
            }
            return response;
        } catch (RestClientException ex) {
            throw new AiServiceUnavailableException(
                    "Failed to reach AI anomaly service at " + properties.getBaseUrl() + ": " + ex.getMessage(),
                    ex);
        }
    }

    public AiServiceStatusResponse.RawModelInfo getModelInfo() {
        ensureEnabled();
        try {
            AiServiceStatusResponse.RawModelInfo info = restClient.get()
                    .uri("/api/v1/model/info")
                    .headers(h -> applyCorrelationHeader(h))
                    .retrieve()
                    .body(AiServiceStatusResponse.RawModelInfo.class);
            if (info == null) {
                throw new AiServiceUnavailableException("AI service returned empty model info");
            }
            return info;
        } catch (RestClientException ex) {
            throw new AiServiceUnavailableException(
                    "AI anomaly service is unreachable at " + properties.getBaseUrl() + ": " + ex.getMessage(),
                    ex);
        }
    }

    private void ensureEnabled() {
        if (!properties.isEnabled()) {
            throw new AiServiceUnavailableException("AI anomaly integration is disabled via configuration");
        }
    }

    private void applyCorrelationHeader(org.springframework.http.HttpHeaders headers) {
        String cid = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (cid != null && !cid.isBlank()) {
            headers.set(CorrelationIdFilter.CORRELATION_ID_HEADER, cid);
        }
    }
}
