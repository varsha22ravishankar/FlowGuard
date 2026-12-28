package com.flowguard.backend.modules.idempotency.service;

import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically purges expired {@code idempotency_records} rows so the table stays bounded
 * and expired keys are cleanly reclaimed.
 */
@Component
@ConditionalOnProperty(prefix = "flowguard.idempotency", name = "cleanup-enabled", havingValue = "true")
public class IdempotencyCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupScheduler.class);

    private final IdempotencyStore idempotencyStore;
    private final Clock clock;

    public IdempotencyCleanupScheduler(IdempotencyStore idempotencyStore, Clock clock) {
        this.idempotencyStore = idempotencyStore;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${flowguard.idempotency.cleanup-fixed-delay-ms:300000}")
    public void purgeExpiredRecords() {
        int removed = idempotencyStore.purgeExpired(Instant.now(clock));
        if (removed > 0) {
            log.info("Purged {} expired idempotency record(s)", removed);
        }
    }
}
