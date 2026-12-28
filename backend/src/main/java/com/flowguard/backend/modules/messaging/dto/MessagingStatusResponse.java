package com.flowguard.backend.modules.messaging.dto;

import java.util.List;

public record MessagingStatusResponse(
        boolean kafkaEnabled,
        boolean outboxRelayEnabled,
        boolean redisEnabled,
        String recoveryLockBackend,
        String consumerGroup,
        List<String> topics,
        long outboxPendingCount,
        long outboxPublishedCount,
        long outboxFailedCount,
        long processedKafkaEventsCount) {}
