package com.flowguard.backend.modules.messaging.controller;

import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.modules.cache.config.FlowGuardRedisProperties;
import com.flowguard.backend.modules.cache.lock.RecoveryCoordinationLock;
import com.flowguard.backend.modules.messaging.config.FlowGuardKafkaProperties;
import com.flowguard.backend.modules.messaging.dto.MessagingStatusResponse;
import com.flowguard.backend.modules.messaging.dto.OutboxRelaySummary;
import com.flowguard.backend.modules.messaging.repository.ProcessedKafkaEventRepository;
import com.flowguard.backend.modules.messaging.service.OutboxKafkaRelayService;
import com.flowguard.backend.modules.monitoring.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operational visibility and manual trigger endpoints for FlowGuard's Kafka Transactional
 * Outbox relay and Redis coordination layer.
 */
@RestController
@RequestMapping("/api/v1/messaging")
public class MessagingController {

    private final OutboxKafkaRelayService relayService;
    private final OutboxEventRepository outboxEventRepository;
    private final ProcessedKafkaEventRepository processedKafkaEventRepository;
    private final FlowGuardKafkaProperties kafkaProperties;
    private final FlowGuardRedisProperties redisProperties;
    private final RecoveryCoordinationLock recoveryCoordinationLock;
    private final Clock clock;

    public MessagingController(
            OutboxKafkaRelayService relayService,
            OutboxEventRepository outboxEventRepository,
            ProcessedKafkaEventRepository processedKafkaEventRepository,
            FlowGuardKafkaProperties kafkaProperties,
            FlowGuardRedisProperties redisProperties,
            RecoveryCoordinationLock recoveryCoordinationLock,
            Clock clock) {
        this.relayService = relayService;
        this.outboxEventRepository = outboxEventRepository;
        this.processedKafkaEventRepository = processedKafkaEventRepository;
        this.kafkaProperties = kafkaProperties;
        this.redisProperties = redisProperties;
        this.recoveryCoordinationLock = recoveryCoordinationLock;
        this.clock = clock;
    }

    @GetMapping("/status")
    public ResponseEntity<ApiResponse<MessagingStatusResponse>> getStatus() {
        FlowGuardKafkaProperties.Topics topics = kafkaProperties.getTopics();
        MessagingStatusResponse status = new MessagingStatusResponse(
                kafkaProperties.isEnabled(),
                kafkaProperties.isOutboxRelayEnabled(),
                redisProperties.isEnabled(),
                recoveryCoordinationLock.backendType(),
                kafkaProperties.getConsumerGroup(),
                List.of(
                        topics.getTransactionEvents(),
                        topics.getRecoveryEvents(),
                        topics.getAnomalyEvents(),
                        topics.transactionEventsDlt(),
                        topics.recoveryEventsDlt(),
                        topics.anomalyEventsDlt()),
                outboxEventRepository.countByStatus(OutboxEventStatus.PENDING),
                outboxEventRepository.countByStatus(OutboxEventStatus.PUBLISHED),
                outboxEventRepository.countByStatus(OutboxEventStatus.FAILED),
                processedKafkaEventRepository.countByConsumerGroup(kafkaProperties.getConsumerGroup()));
        return ResponseEntity.ok(ApiResponse.ok(status, Instant.now(clock)));
    }

    @PostMapping("/outbox/relay")
    public ResponseEntity<ApiResponse<OutboxRelaySummary>> relayOutbox() {
        return ResponseEntity.ok(ApiResponse.ok(relayService.relayPendingEvents(), Instant.now(clock)));
    }
}
