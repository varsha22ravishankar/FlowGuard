package com.flowguard.backend.modules.messaging.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically polls pending Transactional Outbox entries and relays them to Kafka
 * when both Kafka messaging and the background relay scheduler are enabled.
 */
@Component
@ConditionalOnExpression("${flowguard.kafka.enabled:false} and ${flowguard.kafka.outbox-relay-enabled:false}")
public class OutboxRelayScheduler {

    private final OutboxKafkaRelayService relayService;

    public OutboxRelayScheduler(OutboxKafkaRelayService relayService) {
        this.relayService = relayService;
    }

    @Scheduled(fixedDelayString = "${flowguard.kafka.outbox-relay-delay-ms:2000}")
    public void pollAndRelay() {
        relayService.relayPendingEvents();
    }
}
