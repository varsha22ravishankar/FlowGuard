package com.flowguard.backend.modules.messaging.dto;

import java.time.Instant;

public record OutboxRelaySummary(
        Instant executedAt,
        int polledCount,
        int publishedCount,
        int failedCount,
        int skippedOrderingCount,
        long remainingPending) {}
