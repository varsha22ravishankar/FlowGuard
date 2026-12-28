package com.flowguard.backend.modules.messaging.entity;

import com.flowguard.backend.common.persistence.BaseAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Durable deduplication & sequence-tracking record for Kafka consumers.
 *
 * <p>The unique constraint on {@code (event_id, consumer_group)} ensures that even when
 * Kafka delivers the same message multiple times (rebalance, broker retry, replay),
 * downstream side-effects execute strictly once.</p>
 */
@Entity
@Table(
        name = "processed_kafka_events",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_processed_kafka_event_group",
                    columnNames = {"event_id", "consumer_group"})
        },
        indexes = {
            @Index(
                    name = "idx_processed_kafka_agg_seq",
                    columnList = "aggregate_id, consumer_group, sequence_number")
        })
public class ProcessedKafkaEvent extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "event_id", nullable = false, updatable = false, length = 128)
    private String eventId;

    @Column(name = "consumer_group", nullable = false, updatable = false, length = 120)
    private String consumerGroup;

    @Column(name = "topic", nullable = false, updatable = false, length = 120)
    private String topic;

    @Column(name = "partition_num", nullable = false, updatable = false)
    private int partitionNum;

    @Column(name = "record_offset", nullable = false, updatable = false)
    private long recordOffset;

    @Column(name = "aggregate_id", nullable = false, updatable = false)
    private UUID aggregateId;

    @Column(name = "sequence_number", nullable = false, updatable = false)
    private long sequenceNumber;

    @Column(name = "event_type", nullable = false, updatable = false, length = 64)
    private String eventType;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    protected ProcessedKafkaEvent() {
    }

    public ProcessedKafkaEvent(
            String eventId,
            String consumerGroup,
            String topic,
            int partitionNum,
            long recordOffset,
            UUID aggregateId,
            long sequenceNumber,
            String eventType,
            Instant processedAt) {
        this.eventId = eventId;
        this.consumerGroup = consumerGroup;
        this.topic = topic;
        this.partitionNum = partitionNum;
        this.recordOffset = recordOffset;
        this.aggregateId = aggregateId;
        this.sequenceNumber = sequenceNumber;
        this.eventType = eventType;
        this.processedAt = processedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }

    public String getTopic() {
        return topic;
    }

    public int getPartitionNum() {
        return partitionNum;
    }

    public long getRecordOffset() {
        return recordOffset;
    }

    public UUID getAggregateId() {
        return aggregateId;
    }

    public long getSequenceNumber() {
        return sequenceNumber;
    }

    public String getEventType() {
        return eventType;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ProcessedKafkaEvent other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
