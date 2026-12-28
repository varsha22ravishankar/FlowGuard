package com.flowguard.backend.modules.cache.lock;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Fallback no-op coordination lock active when Redis is disabled.
 * Concurrency safety remains enforced by PostgreSQL {@code PESSIMISTIC_WRITE} row locks.
 */
@Component
@ConditionalOnProperty(
        prefix = "flowguard.redis",
        name = "enabled",
        havingValue = "false",
        matchIfMissing = true)
public class NoOpRecoveryCoordinationLock implements RecoveryCoordinationLock {

    @Override
    public Optional<String> tryAcquire(UUID transactionId, Duration ttl) {
        return Optional.of("NOOP_LOCAL_LOCK");
    }

    @Override
    public boolean release(UUID transactionId, String ownerToken) {
        return true;
    }

    @Override
    public boolean isLocked(UUID transactionId) {
        return false;
    }

    @Override
    public String backendType() {
        return "LOCAL_NOOP";
    }
}
