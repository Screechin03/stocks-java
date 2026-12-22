package com.stocks.engineservice;

import com.stocks.contracts.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;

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
     * "Fenced" = Kafka has given up on this producer, because its transaction took too long or a newer one took over.
     * By default Spring logs that and continues with the NEXT batch: the events of this one would be lost. Stop instead;
     * StartOver notices and begins again. (It also handles every other failure, as the AfterRollbackProcessor.)
     */
    @Bean
    ContainerCustomizer<Object, Object, ConcurrentMessageListenerContainer<Object, Object>> neverSkipABatch() {
        return container -> container.getContainerProperties().setStopContainerWhenFenced(true);
    }
}
