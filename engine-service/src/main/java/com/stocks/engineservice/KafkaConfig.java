package com.stocks.engineservice;

import com.stocks.contracts.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.CommonContainerStoppingErrorHandler;
import org.springframework.kafka.listener.CommonErrorHandler;

@Configuration
public class KafkaConfig {

    /**
     * Spring Boot's KafkaAdmin creates these at startup if they don't exist (and leaves them alone if they do).
     * Retention is INFINITE for orders: the log is the source of truth we replay to rebuild the books.
     * Since Phase 8 a restart only needs what came after the last snapshot, so we could delete older orders. We keep
     * them: they are the audit trail, and the way back if a snapshot format changes.
     */
    @Bean
    NewTopic ordersTopic() {
        return TopicBuilder.name(Topics.ORDERS).partitions(Topics.PARTITIONS).replicas(1)
                .config(TopicConfig.RETENTION_MS_CONFIG, "-1")
                .build();
    }

    @Bean
    NewTopic executionsTopic() {
        return TopicBuilder.name(Topics.EXECUTIONS).partitions(Topics.PARTITIONS).replicas(1).build();
    }

    /** One record per partition that matters: the newest. Compaction removes the rest in the background. */
    @Bean
    NewTopic engineSnapshotsTopic() {
        return TopicBuilder.name(Topics.ENGINE_SNAPSHOTS).partitions(Topics.PARTITIONS).replicas(1)
                .compact()
                .config(TopicConfig.MAX_MESSAGE_BYTES_CONFIG, "8388608")
                // Only closed segments are compacted, so close them early or a restart reads hundreds of old snapshots.
                .config(TopicConfig.SEGMENT_BYTES_CONFIG, "16777216")
                .config(TopicConfig.SEGMENT_MS_CONFIG, "3600000")
                .build();
    }

    /**
     * If processing a command fails for an INFRASTRUCTURE reason (e.g. we can't publish events), the in-memory
     * book has already changed but the Kafka transaction rolled back. Retrying that command against the changed
     * book would be wrong. So we stop consuming instead; /actuator/health turns DOWN, and restarting the
     * listener rebuilds the books by replay. ("Crash-only" design: recovery is the same code path as startup.)
     * Spring Boot picks this bean up automatically for every @KafkaListener.
     */
    @Bean
    CommonErrorHandler stopOnError() {
        return new CommonContainerStoppingErrorHandler();
    }
}
