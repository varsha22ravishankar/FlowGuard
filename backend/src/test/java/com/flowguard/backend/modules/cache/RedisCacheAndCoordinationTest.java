package com.flowguard.backend.modules.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowguard.backend.modules.cache.config.FlowGuardCacheConfig;
import com.flowguard.backend.modules.cache.lock.RecoveryCoordinationLock;
import com.flowguard.backend.modules.cache.lock.RedisRecoveryCoordinationLock;
import com.flowguard.backend.modules.cache.service.CacheInvalidationService;
import com.flowguard.backend.modules.recovery.dto.RecoveryActionResult;
import com.flowguard.backend.modules.recovery.service.RecoveryExecutionWorker;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Verifies Redis temporary recovery coordination lock semantics (SET NX PX, TTL bounds,
 * Lua compare-and-delete release, graceful Redis failure fallback), recovery worker peer-lock
 * deferral, and read-through cache invalidation.
 */
@SpringBootTest
@ActiveProfiles("test")
class RedisCacheAndCoordinationTest {

    @Autowired
    private RecoveryExecutionWorker recoveryExecutionWorker;

    @MockitoBean
    private RecoveryCoordinationLock recoveryCoordinationLock;

    @Test
    @SuppressWarnings("unchecked")
    void redisLockEnforcesAtomicSetNxTtlBoundsAndLuaTokenRelease() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Boolean.TRUE);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L);

        RedisRecoveryCoordinationLock lock = new RedisRecoveryCoordinationLock(redisTemplate);
        UUID txId = UUID.randomUUID();

        // Request an unsafe 1-second TTL -> clamped to safe 5-second minimum
        Optional<String> token = lock.tryAcquire(txId, Duration.ofSeconds(1));
        assertThat(token).isPresent();
        assertThat(lock.backendType()).isEqualTo("REDIS");

        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOps).setIfAbsent(
                eq(RedisRecoveryCoordinationLock.KEY_PREFIX + txId),
                eq(token.get()),
                ttlCaptor.capture());
        assertThat(ttlCaptor.getValue()).isEqualTo(Duration.ofSeconds(5));

        // Release strictly via atomic Lua script with owner token
        boolean released = lock.release(txId, token.get());
        assertThat(released).isTrue();
        verify(redisTemplate).execute(
                any(RedisScript.class),
                eq(java.util.List.of(RedisRecoveryCoordinationLock.KEY_PREFIX + txId)),
                eq(token.get()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisLockRejectsPeerContentionAndFallsBackGracefullyOnRedisOutage() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        RedisRecoveryCoordinationLock lock = new RedisRecoveryCoordinationLock(redisTemplate);
        UUID txId = UUID.randomUUID();

        // 1. Peer holds lock -> returns empty Optional
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Boolean.FALSE);
        assertThat(lock.tryAcquire(txId, Duration.ofSeconds(30))).isEmpty();

        // 2. Redis unreachable -> degrades gracefully to DB-lock fallback so recovery never halts
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("Connection refused"));
        Optional<String> fallbackToken = lock.tryAcquire(txId, Duration.ofSeconds(30));
        assertThat(fallbackToken).isPresent();
        assertThat(lock.release(txId, fallbackToken.get())).isTrue();
    }

    @Test
    void recoveryWorkerDefersSafelyWhenPeerHoldsCoordinationLease() {
        UUID txId = UUID.randomUUID();
        when(recoveryCoordinationLock.tryAcquire(eq(txId), any(Duration.class)))
                .thenReturn(Optional.empty());

        RecoveryActionResult result = recoveryExecutionWorker.recoverTransaction(txId, null, true);

        assertThat(result.outcome()).isEqualTo("DEFERRED_LOCKED_BY_PEER");
        assertThat(result.transactionId()).isEqualTo(txId);
    }

    @Test
    void cacheInvalidationServiceEvictsDerivedTelemetryCachesCleanly() {
        ConcurrentMapCacheManager cacheManager = new ConcurrentMapCacheManager(
                FlowGuardCacheConfig.DASHBOARD_SUMMARY_CACHE,
                FlowGuardCacheConfig.PROVIDER_HEALTH_CACHE,
                FlowGuardCacheConfig.PROVIDER_CATALOG_CACHE);

        Cache dashboardCache = cacheManager.getCache(FlowGuardCacheConfig.DASHBOARD_SUMMARY_CACHE);
        Cache healthCache = cacheManager.getCache(FlowGuardCacheConfig.PROVIDER_HEALTH_CACHE);
        Cache catalogCache = cacheManager.getCache(FlowGuardCacheConfig.PROVIDER_CATALOG_CACHE);
        assertThat(dashboardCache).isNotNull();
        assertThat(healthCache).isNotNull();
        assertThat(catalogCache).isNotNull();

        dashboardCache.put("summary", "cached-dashboard");
        healthCache.put("all", "cached-health");
        catalogCache.put("all", "cached-catalog");

        CacheInvalidationService invalidationService = new CacheInvalidationService(cacheManager);
        invalidationService.evictAllTelemetry();

        assertThat(dashboardCache.get("summary")).isNull();
        assertThat(healthCache.get("all")).isNull();
        assertThat(catalogCache.get("all")).isNotNull();

        invalidationService.evictProviderCatalog();
        assertThat(catalogCache.get("all")).isNull();
    }
}
