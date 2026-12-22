package com.stocks.order.messaging;

import com.stocks.contracts.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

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

    @Bean
    NewTopic shortsTopic() {
        return TopicBuilder.name(Topics.SHORTS).partitions(Topics.PARTITIONS).replicas(1).compact().build();
    }

    /**
     * There must be exactly ONE bean of this type: with two, Spring Boot can't choose, and quietly uses neither.
     *
     * The database is down? Then every event after this one would fail too, so wait and try the SAME event again, for
     * as long as it takes. Spring's default gives up after 10 quick tries and moves on: a stop-loss would miss its
     * price. Unreadable messages never get here, the listener skips them itself.
     */
    @Bean
    CommonErrorHandler retryForever() {
        return new DefaultErrorHandler(new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}
