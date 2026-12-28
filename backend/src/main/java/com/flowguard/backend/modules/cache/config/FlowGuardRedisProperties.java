package com.flowguard.backend.modules.cache.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for FlowGuard's Redis cache and temporary recovery locks.
 *
 * <p>Redis is strictly an ephemeral acceleration and coordination layer with bounded
 * TTLs — PostgreSQL always remains the authoritative source of truth for transactions.</p>
 */
@Component
@ConfigurationProperties(prefix = "flowguard.redis")
public class FlowGuardRedisProperties {

    private boolean enabled = false;
    private Cache cache = new Cache();
    private long recoveryLockTtlSeconds = 30L;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Cache getCache() {
        return cache;
    }

    public void setCache(Cache cache) {
        this.cache = cache;
    }

    public long getRecoveryLockTtlSeconds() {
        return recoveryLockTtlSeconds;
    }

    public void setRecoveryLockTtlSeconds(long recoveryLockTtlSeconds) {
        this.recoveryLockTtlSeconds = recoveryLockTtlSeconds;
    }

    public static class Cache {
        private long providerCatalogTtlSeconds = 60L;
        private long providerHealthTtlSeconds = 15L;
        private long dashboardSummaryTtlSeconds = 10L;

        public long getProviderCatalogTtlSeconds() {
            return providerCatalogTtlSeconds;
        }

        public void setProviderCatalogTtlSeconds(long providerCatalogTtlSeconds) {
            this.providerCatalogTtlSeconds = providerCatalogTtlSeconds;
        }

        public long getProviderHealthTtlSeconds() {
            return providerHealthTtlSeconds;
        }

        public void setProviderHealthTtlSeconds(long providerHealthTtlSeconds) {
            this.providerHealthTtlSeconds = providerHealthTtlSeconds;
        }

        public long getDashboardSummaryTtlSeconds() {
            return dashboardSummaryTtlSeconds;
        }

        public void setDashboardSummaryTtlSeconds(long dashboardSummaryTtlSeconds) {
            this.dashboardSummaryTtlSeconds = dashboardSummaryTtlSeconds;
        }
    }
}
