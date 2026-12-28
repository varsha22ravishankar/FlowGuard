package com.flowguard.backend.modules.monitoring.config;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "flowguard.ai")
public class AiServiceProperties {

    private boolean enabled = true;
    private String baseUrl = "http://localhost:8000";
    private int connectTimeoutMs = 2000;
    private int readTimeoutMs = 5000;
    private BigDecimal anomalyThreshold = new BigDecimal("0.6500");

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public BigDecimal getAnomalyThreshold() {
        return anomalyThreshold;
    }

    public void setAnomalyThreshold(BigDecimal anomalyThreshold) {
        this.anomalyThreshold = anomalyThreshold;
    }
}
