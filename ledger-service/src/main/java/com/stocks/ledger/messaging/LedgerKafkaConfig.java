package com.stocks.ledger.messaging;

import com.stocks.contracts.Topics;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import com.stocks.ledger.domain.LedgerExceptions.MissingHoldException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class LedgerKafkaConfig {

    /** Events the ledger could not process. Someone must look at every message that lands here. */
    public static final String DEAD_LETTERS = "ledger-dlt";

    @Bean
    NewTopic ledgerDeadLetterTopic() {
        return TopicBuilder.name(DEAD_LETTERS).partitions(Topics.PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic fillsTopic() {
        return TopicBuilder.name(Topics.FILLS).partitions(Topics.PARTITIONS).replicas(1).build();
    }

    /**
     * What happens when processing an event throws:
     *  - TRANSIENT errors (database briefly down, deadlock): retry 3 times, 1 second apart.
     *  - PERMANENT errors (unreadable message, no hold for that order, broken invariant): retrying can't help,
     *    so don't. Either way, if it still fails, publish the event to the DEAD LETTER TOPIC and move on.
     *
     * Why not stop like the engine does? The ledger has no in-memory state to corrupt; each event is its own DB
     * transaction. One bad event shouldn't stop settlement for everyone else. But we never silently DROP it either.
     */
    @Bean
    CommonErrorHandler ledgerErrorHandler(KafkaOperations<?, ?> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, ex) -> new TopicPartition(DEAD_LETTERS, record.partition()));
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1_000L, 3));
        handler.addNotRetryableExceptions(ExecutionsConsumer.UnreadableEventException.class,
                MissingHoldException.class, LedgerInvariantException.class, IllegalArgumentException.class);
        return handler;
    }
}
