package com.flowguard.backend.modules.messaging.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "flowguard.kafka")
public class FlowGuardKafkaProperties {

    private boolean enabled = false;
    private String consumerGroup = "flowguard-event-processors";
    private boolean outboxRelayEnabled = false;
    private long outboxRelayDelayMs = 2000L;
    private int outboxBatchSize = 50;
    private int outboxMaxRetries = 5;
    private int consumerRetryAttempts = 2;
    private long consumerRetryBackoffMs = 200L;
    private Topics topics = new Topics();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }

    public void setConsumerGroup(String consumerGroup) {
        this.consumerGroup = consumerGroup;
    }

    public boolean isOutboxRelayEnabled() {
        return outboxRelayEnabled;
    }

    public void setOutboxRelayEnabled(boolean outboxRelayEnabled) {
        this.outboxRelayEnabled = outboxRelayEnabled;
    }

    public long getOutboxRelayDelayMs() {
        return outboxRelayDelayMs;
    }

    public void setOutboxRelayDelayMs(long outboxRelayDelayMs) {
        this.outboxRelayDelayMs = outboxRelayDelayMs;
    }

    public int getOutboxBatchSize() {
        return outboxBatchSize;
    }

    public void setOutboxBatchSize(int outboxBatchSize) {
        this.outboxBatchSize = outboxBatchSize;
    }

    public int getOutboxMaxRetries() {
        return outboxMaxRetries;
    }

    public void setOutboxMaxRetries(int outboxMaxRetries) {
        this.outboxMaxRetries = outboxMaxRetries;
    }

    public int getConsumerRetryAttempts() {
        return consumerRetryAttempts;
    }

    public void setConsumerRetryAttempts(int consumerRetryAttempts) {
        this.consumerRetryAttempts = consumerRetryAttempts;
    }

    public long getConsumerRetryBackoffMs() {
        return consumerRetryBackoffMs;
    }

    public void setConsumerRetryBackoffMs(long consumerRetryBackoffMs) {
        this.consumerRetryBackoffMs = consumerRetryBackoffMs;
    }

    public Topics getTopics() {
        return topics;
    }

    public void setTopics(Topics topics) {
        this.topics = topics;
    }

    public static class Topics {
        private String transactionEvents = "flowguard.transactions.events";
        private String recoveryEvents = "flowguard.transactions.recovery";
        private String anomalyEvents = "flowguard.transactions.anomalies";
        private String dltSuffix = ".dlt";
        private int partitions = 3;
        private short replicas = 1;

        public String getTransactionEvents() {
            return transactionEvents;
        }

        public void setTransactionEvents(String transactionEvents) {
            this.transactionEvents = transactionEvents;
        }

        public String getRecoveryEvents() {
            return recoveryEvents;
        }

        public void setRecoveryEvents(String recoveryEvents) {
            this.recoveryEvents = recoveryEvents;
        }

        public String getAnomalyEvents() {
            return anomalyEvents;
        }

        public void setAnomalyEvents(String anomalyEvents) {
            this.anomalyEvents = anomalyEvents;
        }

        public String getDltSuffix() {
            return dltSuffix;
        }

        public void setDltSuffix(String dltSuffix) {
            this.dltSuffix = dltSuffix;
        }

        public int getPartitions() {
            return partitions;
        }

        public void setPartitions(int partitions) {
            this.partitions = partitions;
        }

        public short getReplicas() {
            return replicas;
        }

        public void setReplicas(short replicas) {
            this.replicas = replicas;
        }

        public String transactionEventsDlt() {
            return transactionEvents + dltSuffix;
        }

        public String recoveryEventsDlt() {
            return recoveryEvents + dltSuffix;
        }

        public String anomalyEventsDlt() {
            return anomalyEvents + dltSuffix;
        }
    }
}
