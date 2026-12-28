package com.flowguard.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.cache.lock.RecoveryCoordinationLock;
import com.flowguard.backend.modules.messaging.repository.ProcessedKafkaEventRepository;
import com.flowguard.backend.modules.monitoring.repository.OutboxEventRepository;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Full-infrastructure Testcontainers integration test booting real Dockerized
 * PostgreSQL 16, Apache Kafka, and Redis 7 containers.
 *
 * <p>Uses {@code disabledWithoutDocker = true} so it executes automatically on Docker-enabled
 * developer workstations and GitHub Actions CI runners, and skips cleanly when no local Docker
 * daemon is installed.</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class FlowGuardTestcontainersIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("flowguard_tc")
                    .withUsername("flowguard")
                    .withPassword("flowguard_tc_pass");

    @Container
    static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));

    @Container
    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                    .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerContainerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");

        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("flowguard.kafka.enabled", () -> "true");
        registry.add("flowguard.kafka.outbox-relay-enabled", () -> "false");
        registry.add("flowguard.kafka.consumer-group", () -> "flowguard-tc-group");

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("flowguard.redis.enabled", () -> "true");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PaymentProviderRepository paymentProviderRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ProcessedKafkaEventRepository processedKafkaEventRepository;

    @Autowired
    private RecoveryCoordinationLock recoveryCoordinationLock;

    @Test
    void runsEndToEndAgainstRealPostgresKafkaAndRedisContainers() throws Exception {
        // 1. Verify real Redis distributed lock works against Redis 7 container
        assertThat(recoveryCoordinationLock.backendType()).isEqualTo("REDIS");
        UUID lockTxId = UUID.randomUUID();
        Optional<String> token = recoveryCoordinationLock.tryAcquire(lockTxId, Duration.ofSeconds(15));
        assertThat(token).isPresent();
        assertThat(recoveryCoordinationLock.tryAcquire(lockTxId, Duration.ofSeconds(15))).isEmpty();
        assertThat(recoveryCoordinationLock.release(lockTxId, token.get())).isTrue();
        assertThat(recoveryCoordinationLock.isLocked(lockTxId)).isFalse();

        // 2. Verify PostgreSQL 16 + Flyway V1-V8 + Transaction lifecycle + Outbox -> Kafka
        String providerCode = "TC_UPI_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        paymentProviderRepository.saveAndFlush(new PaymentProvider(
                providerCode,
                "Testcontainers Simulated Provider",
                ProviderStatus.ACTIVE,
                90,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                3));

        MvcResult createRes = mockMvc.perform(post("/api/v1/transactions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "amount": 880.00,
                                  "currency": "USD",
                                  "providerCode": "%s",
                                  "payerIdentifier": "tc-payer",
                                  "payeeIdentifier": "tc-payee"
                                }
                                """.formatted(providerCode)))
                .andExpect(status().isCreated())
                .andReturn();

        UUID txId = UUID.fromString(objectMapper.readTree(createRes.getResponse().getContentAsString())
                .path("data").path("id").asText());

        mockMvc.perform(post("/api/v1/transactions/{id}/process", txId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "simulationScenario": "SUCCESS" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));

        mockMvc.perform(post("/api/v1/messaging/outbox/relay"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.failedCount").value(0));

        assertThat(outboxEventRepository
                        .findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc("Transaction", txId))
                .allMatch(e -> e.getStatus() == OutboxEventStatus.PUBLISHED);

        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline
                && processedKafkaEventRepository
                        .findByAggregateIdAndConsumerGroupOrderBySequenceNumberAsc(txId, "flowguard-tc-group")
                        .size() < 4) {
            Thread.sleep(150);
        }
        assertThat(processedKafkaEventRepository
                        .findByAggregateIdAndConsumerGroupOrderBySequenceNumberAsc(txId, "flowguard-tc-group"))
                .hasSizeGreaterThanOrEqualTo(4);

        mockMvc.perform(get("/api/v1/messaging/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.kafkaEnabled").value(true))
                .andExpect(jsonPath("$.data.redisEnabled").value(true))
                .andExpect(jsonPath("$.data.recoveryLockBackend").value("REDIS"));
    }
}
