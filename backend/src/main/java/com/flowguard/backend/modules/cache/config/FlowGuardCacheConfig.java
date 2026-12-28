package com.flowguard.backend.modules.cache.config;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import com.fasterxml.jackson.databind.jsontype.PolymorphicTypeValidator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Configures short-TTL Redis caching for read-only operational telemetry and provider
 * metadata with automatic fallback to PostgreSQL whenever Redis is unreachable or disabled.
 *
 * <p><strong>Governance invariant:</strong> Authoritative transaction records and financial
 * state transitions are NEVER cached as a source of truth in Redis.</p>
 */
@Configuration
@EnableCaching
public class FlowGuardCacheConfig implements CachingConfigurer {

    public static final String PROVIDER_CATALOG_CACHE = "provider-catalog";
    public static final String PROVIDER_HEALTH_CACHE = "provider-health";
    public static final String DASHBOARD_SUMMARY_CACHE = "dashboard-summary";

    private static final Logger log = LoggerFactory.getLogger(FlowGuardCacheConfig.class);

    @Bean
    @ConditionalOnProperty(prefix = "flowguard.redis", name = "enabled", havingValue = "true")
    public CacheManager redisCacheManager(
            RedisConnectionFactory connectionFactory,
            FlowGuardRedisProperties redisProperties) {

        ObjectMapper redisMapper = new ObjectMapper();
        redisMapper.registerModule(new JavaTimeModule());
        PolymorphicTypeValidator ptv = BasicPolymorphicTypeValidator.builder()
                .allowIfSubType("com.flowguard.backend.")
                .allowIfSubType("java.util.")
                .allowIfSubType("java.time.")
                .allowIfSubType("java.math.")
                .build();
        redisMapper.activateDefaultTyping(ptv, ObjectMapper.DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY);

        GenericJackson2JsonRedisSerializer valueSerializer =
                new GenericJackson2JsonRedisSerializer(redisMapper);

        RedisCacheConfiguration baseConfig = RedisCacheConfiguration.defaultCacheConfig()
                .prefixCacheNameWith("flowguard:cache:")
                .entryTtl(Duration.ofSeconds(clampTtl(redisProperties.getCache().getProviderHealthTtlSeconds(), 5, 300)))
                .disableCachingNullValues()
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(
                        new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(
                        valueSerializer));

        Map<String, RedisCacheConfiguration> perCacheTtls = new HashMap<>();
        perCacheTtls.put(
                PROVIDER_CATALOG_CACHE,
                baseConfig.entryTtl(Duration.ofSeconds(
                        clampTtl(redisProperties.getCache().getProviderCatalogTtlSeconds(), 5, 300))));
        perCacheTtls.put(
                PROVIDER_HEALTH_CACHE,
                baseConfig.entryTtl(Duration.ofSeconds(
                        clampTtl(redisProperties.getCache().getProviderHealthTtlSeconds(), 5, 120))));
        perCacheTtls.put(
                DASHBOARD_SUMMARY_CACHE,
                baseConfig.entryTtl(Duration.ofSeconds(
                        clampTtl(redisProperties.getCache().getDashboardSummaryTtlSeconds(), 5, 60))));

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(baseConfig)
                .withInitialCacheConfigurations(perCacheTtls)
                .build();
    }

    @Bean
    @ConditionalOnMissingBean(CacheManager.class)
    public CacheManager fallbackNoOpCacheManager() {
        return new NoOpCacheManager();
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException ex, Cache cache, Object key) {
                log.warn("Redis cache GET degraded for cache={} key={}: {} (falling back to PostgreSQL)",
                        cache.getName(), key, ex.getMessage());
            }

            @Override
            public void handleCachePutError(RuntimeException ex, Cache cache, Object key, Object value) {
                log.warn("Redis cache PUT degraded for cache={} key={}: {}",
                        cache.getName(), key, ex.getMessage());
            }

            @Override
            public void handleCacheEvictError(RuntimeException ex, Cache cache, Object key) {
                log.warn("Redis cache EVICT degraded for cache={} key={}: {}",
                        cache.getName(), key, ex.getMessage());
            }

            @Override
            public void handleCacheClearError(RuntimeException ex, Cache cache) {
                log.warn("Redis cache CLEAR degraded for cache={}: {}",
                        cache.getName(), ex.getMessage());
            }
        };
    }

    private long clampTtl(long configuredSeconds, long minSeconds, long maxSeconds) {
        return Math.max(minSeconds, Math.min(maxSeconds, configuredSeconds));
    }
}
