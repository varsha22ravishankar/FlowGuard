package com.flowguard.backend.modules.messaging.config;

import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Configures idempotent, ordered Kafka producers, manual-ack consumers, domain topics,
 * and Dead-Letter Topic (DLT) error recovery.
 */
@Configuration
@EnableKafka
@ConditionalOnProperty(prefix = "flowguard.kafka", name = "enabled", havingValue = "true")
public class KafkaMessagingConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    private final FlowGuardKafkaProperties kafkaProperties;

    public KafkaMessagingConfig(FlowGuardKafkaProperties kafkaProperties) {
        this.kafkaProperties = kafkaProperties;
    }

    // ------------------------------------------------------------------
    // Kafka Topics & Dead-Letter Topics
    // ------------------------------------------------------------------

    @Bean
    public NewTopic transactionEventsTopic() {
        return TopicBuilder.name(kafkaProperties.getTopics().getTransactionEvents())
                .partitions(kafkaProperties.getTopics().getPartitions())
                .replicas(kafkaProperties.getTopics().getReplicas())
                .build();
    }

    @Bean
    public NewTopic recoveryEventsTopic() {
        return TopicBuilder.name(kafkaProperties.getTopics().getRecoveryEvents())
                .partitions(kafkaProperties.getTopics().getPartitions())
                .replicas(kafkaProperties.getTopics().getReplicas())
                .build();
    }

    @Bean
    public NewTopic anomalyEventsTopic() {
        return TopicBuilder.name(kafkaProperties.getTopics().getAnomalyEvents())
                .partitions(kafkaProperties.getTopics().getPartitions())
                .replicas(kafkaProperties.getTopics().getReplicas())
                .build();
    }

    @Bean
    public NewTopic transactionEventsDltTopic() {
        return TopicBuilder.name(kafkaProperties.getTopics().transactionEventsDlt())
                .partitions(kafkaProperties.getTopics().getPartitions())
                .replicas(kafkaProperties.getTopics().getReplicas())
                .build();
    }

    @Bean
    public NewTopic recoveryEventsDltTopic() {
        return TopicBuilder.name(kafkaProperties.getTopics().recoveryEventsDlt())
                .partitions(kafkaProperties.getTopics().getPartitions())
                .replicas(kafkaProperties.getTopics().getReplicas())
                .build();
    }

    @Bean
    public NewTopic anomalyEventsDltTopic() {
        return TopicBuilder.name(kafkaProperties.getTopics().anomalyEventsDlt())
                .partitions(kafkaProperties.getTopics().getPartitions())
                .replicas(kafkaProperties.getTopics().getReplicas())
                .build();
    }

    // ------------------------------------------------------------------
    // Idempotent, Order-Preserving Producer
    // ------------------------------------------------------------------

    @Bean
    public ProducerFactory<String, String> flowGuardProducerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        // Strong durability + idempotent producer guarantees per-partition ordering without broker duplicates
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
        props.put(ProducerConfig.RETRIES_CONFIG, 5);
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 30000);
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 10000);
        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean
    public KafkaTemplate<String, String> flowGuardKafkaTemplate(
            ProducerFactory<String, String> flowGuardProducerFactory) {
        return new KafkaTemplate<>(flowGuardProducerFactory);
    }

    // ------------------------------------------------------------------
    // Consumer Factory & DLT Error Handler
    // ------------------------------------------------------------------

    @Bean
    public ConsumerFactory<String, String> flowGuardConsumerFactory() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, kafkaProperties.getConsumerGroup());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 25);
        return new DefaultKafkaConsumerFactory<>(props);
    }

    @Bean
    public CommonErrorHandler flowGuardKafkaErrorHandler(
            KafkaTemplate<String, String> flowGuardKafkaTemplate) {
        String dltSuffix = kafkaProperties.getTopics().getDltSuffix();
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                flowGuardKafkaTemplate,
                (record, ex) -> new TopicPartition(record.topic() + dltSuffix, record.partition()));

        FixedBackOff backOff = new FixedBackOff(
                kafkaProperties.getConsumerRetryBackoffMs(),
                kafkaProperties.getConsumerRetryAttempts());

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, backOff);
        errorHandler.setCommitRecovered(true);
        return errorHandler;
    }

    @Bean(name = "kafkaListenerContainerFactory")
    public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<String, String> flowGuardConsumerFactory,
            CommonErrorHandler flowGuardKafkaErrorHandler) {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(flowGuardConsumerFactory);
        factory.setCommonErrorHandler(flowGuardKafkaErrorHandler);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        return factory;
    }
}
