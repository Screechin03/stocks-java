package com.stocks.order.messaging;

import com.stocks.contracts.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Same definitions as in engine-service, so whichever service starts first creates the topics correctly
 * (the broker has auto-creation turned off, which would otherwise create them with 1 partition).
 * Creating a topic that already exists is a no-op.
 */
@Configuration
public class KafkaTopicsConfig {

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
}
