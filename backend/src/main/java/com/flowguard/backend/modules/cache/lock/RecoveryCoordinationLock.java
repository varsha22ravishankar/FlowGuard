package com.flowguard.backend.modules.cache.lock;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Temporary distributed coordination lock used to prevent redundant cross-instance
 * recovery contention on the same transaction.
 *
 * <p>Always paired with PostgreSQL {@code PESSIMISTIC_WRITE} row locks as the
 * authoritative concurrency barrier — this lock is strictly temporary coordination
 * with bounded expiration, never the source of truth.</p>
 */
public interface RecoveryCoordinationLock {

    /**
     * Attempts to acquire an expiring coordination lease for a transaction recovery workflow.
     *
     * @return owner token if lease was acquired, or {@link Optional#empty()} if another worker holds it
     */
    Optional<String> tryAcquire(UUID transactionId, Duration ttl);

    /**
     * Releases the coordination lease strictly if the stored owner token matches.
     */
    boolean release(UUID transactionId, String ownerToken);

    /**
     * Diagnostic check indicating whether an active lease key currently exists.
     */
    boolean isLocked(UUID transactionId);

    /**
     * Identifies the backing coordination implementation ({@code REDIS} or {@code LOCAL_NOOP}).
     */
    String backendType();
}
