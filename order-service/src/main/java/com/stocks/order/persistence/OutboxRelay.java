package com.stocks.order.persistence;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Copies unpublished outbox rows to Kafka, oldest first, every 20 ms.
 *
 * The first version sent one row, waited for Kafka, committed to MySQL, and went on to the next: 13 ms per message.
 * That is 75 orders per second, and a live run with busy bots simply outran it. Now a whole batch shares ONE Kafka
 * transaction and ONE UPDATE. Batching is the standard answer whenever the waiting costs more than the work.
 *
 * Guarantees and their limits:
 *  - ORDER: a batch is all-or-nothing. Plain async sends would be as fast, but if message 5 failed and 6 went
 *    through, the retry would put 5 after 6: a cancel overtaking its order. The engine reads only committed
 *    messages (isolation.level = read_committed), so it never sees a half-sent batch.
 *  - AT-LEAST-ONCE: if we crash after Kafka committed but before the UPDATE, the batch is sent again on restart.
 *    The engine ignores duplicate NewOrders (by order ID), and duplicate cancels are harmless.
 *  - ONE RELAY: the fixed transactional ID makes Kafka "fence" (reject) the older producer when a second instance
 *    starts. For real failover use a lock (e.g. ShedLock), or Debezium reading the MySQL binlog instead of polling.
 */
@Component
public class OutboxRelay implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final Clock clock;
    private final DefaultKafkaProducerFactory<String, String> producers;
    private final KafkaTemplate<String, String> kafka;

    /**
     * Our own producer, not a bean. Setting spring.kafka.producer.transaction-id-prefix instead would make EVERY
     * producer and listener in this service transactional, and Boot would register a KafkaTransactionManager next
     * to the JPA one, leaving @Transactional ambiguous.
     */
    public OutboxRelay(OutboxRepository outbox, ProducerFactory<?, ?> defaults, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
        Map<String, Object> config = new HashMap<>(defaults.getConfigurationProperties()); // what application.yml says
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.TRANSACTION_TIMEOUT_CONFIG, 10_000);
        this.producers = new DefaultKafkaProducerFactory<>(config);
        this.producers.setTransactionIdPrefix("order-outbox-");
        this.kafka = new KafkaTemplate<>(producers);
    }

    /** fixedDelay: the next run starts 20 ms after the previous one FINISHED, so runs never overlap. */
    @Scheduled(fixedDelayString = "${outbox.poll-interval-ms:20}")
    public void relay() {
        List<OutboxMessage> batch = outbox.findTop200ByPublishedAtIsNullOrderByIdAsc();
        if (batch.isEmpty()) {
            return;
        }
        try {
            kafka.executeInTransaction(tx -> {
                batch.forEach(m -> tx.send(m.topic(), m.messageKey(), m.payload()));
                return null; // returning normally commits: it waits for every send, and fails if any of them failed
            });
        } catch (RuntimeException e) {
            log.warn("outbox relay paused at message {}: {} (will retry)", batch.getFirst().id(), e.getMessage());
            return;
        }
        outbox.markPublished(batch.stream().map(OutboxMessage::id).toList(), clock.instant());
    }

    @Override
    public void destroy() {
        producers.destroy();
    }
}
