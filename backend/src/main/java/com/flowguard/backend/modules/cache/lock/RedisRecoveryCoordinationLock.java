package com.flowguard.backend.modules.cache.lock;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis-backed temporary recovery lease using atomic {@code SET NX PX} acquisition and
 * Lua compare-and-delete release so a slow worker can never delete another node's lock.
 */
@Component
@ConditionalOnProperty(prefix = "flowguard.redis", name = "enabled", havingValue = "true")
public class RedisRecoveryCoordinationLock implements RecoveryCoordinationLock {

    public static final String KEY_PREFIX = "flowguard:lock:recovery:tx:";
    private static final String FALLBACK_TOKEN = "FALLBACK_DB_LOCK";
    private static final Duration MIN_TTL = Duration.ofSeconds(5);
    private static final Duration MAX_TTL = Duration.ofSeconds(300);

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private static final Logger log = LoggerFactory.getLogger(RedisRecoveryCoordinationLock.class);

    private final StringRedisTemplate redisTemplate;

    public RedisRecoveryCoordinationLock(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Optional<String> tryAcquire(UUID transactionId, Duration ttl) {
        String key = lockKey(transactionId);
        String ownerToken = UUID.randomUUID().toString();
        Duration boundedTtl = clampTtl(ttl);
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, ownerToken, boundedTtl);
            if (Boolean.TRUE.equals(acquired)) {
                return Optional.of(ownerToken);
            }
            return Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("Redis lock acquire degraded for tx={}: {} (falling back to PostgreSQL row lock)",
                    transactionId, ex.getMessage());
            return Optional.of(FALLBACK_TOKEN);
        }
    }

    @Override
    public boolean release(UUID transactionId, String ownerToken) {
        if (ownerToken == null || FALLBACK_TOKEN.equals(ownerToken)) {
            return true;
        }
        try {
            Long deleted = redisTemplate.execute(RELEASE_SCRIPT, List.of(lockKey(transactionId)), ownerToken);
            return Long.valueOf(1L).equals(deleted);
        } catch (RuntimeException ex) {
            log.warn("Redis lock release degraded for tx={}: {} (lease will expire safely via TTL)",
                    transactionId, ex.getMessage());
            return false;
        }
    }

    @Override
    public boolean isLocked(UUID transactionId) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(lockKey(transactionId)));
        } catch (RuntimeException ex) {
            log.warn("Redis lock status check degraded for tx={}: {}", transactionId, ex.getMessage());
            return false;
        }
    }

    @Override
    public String backendType() {
        return "REDIS";
    }

    static String lockKey(UUID transactionId) {
        return KEY_PREFIX + transactionId;
    }

    private Duration clampTtl(Duration requested) {
        if (requested == null || requested.compareTo(MIN_TTL) < 0) {
            return MIN_TTL;
        }
        if (requested.compareTo(MAX_TTL) > 0) {
            return MAX_TTL;
        }
        return requested;
    }
}
