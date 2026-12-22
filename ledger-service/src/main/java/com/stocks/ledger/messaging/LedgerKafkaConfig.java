package com.stocks.ledger.messaging;

import com.stocks.contracts.Topics;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import com.stocks.ledger.domain.LedgerExceptions.MissingHoldException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.CannotCreateTransactionException;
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

    /** Compacted: Kafka keeps the latest message per key for ever. A new consumer learns every position from the start. */
    @Bean
    NewTopic shortsTopic() {
        return TopicBuilder.name(Topics.SHORTS).partitions(Topics.PARTITIONS).replicas(1).compact().build();
    }

    /**
     * What happens when processing an event throws:
     *  - The DATABASE is down or overloaded: nothing is wrong with the event. Retry it for as long as it takes.
     *    Giving up here would pour every trade of a 5 minute outage into the dead letter topic.
     *  - PERMANENT errors (unreadable message, no hold for that order, broken invariant): retrying can't help,
     *    so don't. Publish the event to the DEAD LETTER TOPIC and move on.
     *  - ANYTHING ELSE: we don't know. Retry 3 times, 1 second apart, then the dead letter topic.
     *
     * Why not stop like the engine does? The ledger has no in-memory state to corrupt; each event is its own DB
     * transaction. One bad event shouldn't stop settlement for everyone else. But we never silently DROP it either.
     */
    @Bean
    CommonErrorHandler ledgerErrorHandler(KafkaOperations<?, ?> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, ex) -> new TopicPartition(DEAD_LETTERS, record.partition()));
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1_000L, 3));
        handler.setBackOffFunction((record, e) -> databaseTrouble(e) ? new FixedBackOff(1_000L, FixedBackOff.UNLIMITED_ATTEMPTS) : null);
        handler.addNotRetryableExceptions(ExecutionsConsumer.UnreadableEventException.class,
                MissingHoldException.class, LedgerInvariantException.class, IllegalArgumentException.class);
        return handler;
    }

    private static boolean databaseTrouble(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof CannotCreateTransactionException || t instanceof TransientDataAccessException
                    || t instanceof DataAccessResourceFailureException || t instanceof RecoverableDataAccessException) {
                return true;
            }
        }
        return false;
    }
}
