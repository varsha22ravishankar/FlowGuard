package com.flowguard.backend.modules.cache.service;

import com.flowguard.backend.modules.cache.config.FlowGuardCacheConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;

/**
 * Safely invalidates derived read-through caches when domain events or provider
 * configuration updates occur. Failures degrade gracefully without interrupting writes.
 */
@Service
public class CacheInvalidationService {

    private static final Logger log = LoggerFactory.getLogger(CacheInvalidationService.class);

    private final CacheManager cacheManager;

    public CacheInvalidationService(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    public void evictDashboardSummary() {
        clearCacheSafely(FlowGuardCacheConfig.DASHBOARD_SUMMARY_CACHE);
    }

    public void evictProviderHealth() {
        clearCacheSafely(FlowGuardCacheConfig.PROVIDER_HEALTH_CACHE);
    }

    public void evictProviderCatalog() {
        clearCacheSafely(FlowGuardCacheConfig.PROVIDER_CATALOG_CACHE);
    }

    public void evictAllTelemetry() {
        evictDashboardSummary();
        evictProviderHealth();
    }

    private void clearCacheSafely(String cacheName) {
        try {
            Cache cache = cacheManager.getCache(cacheName);
            if (cache != null) {
                cache.clear();
            }
        } catch (RuntimeException ex) {
            log.warn("Non-fatal cache clear failure for {}: {}", cacheName, ex.getMessage());
        }
    }
}
