package com.stocks.order.persistence;

import com.stocks.order.metrics.OrderJourney;
import com.stocks.order.metrics.Traces;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Copies outbox rows to Kafka, oldest first, each batch as ONE Kafka transaction, then marks them published.
 *
 * Guarantees and their limits:
 *  - ORDER: a batch is all-or-nothing. Plain async sends would be as fast, but if message 5 failed and 6 went
 *    through, the retry would put 5 after 6: a cancel overtaking its order. The engine reads only committed
 *    messages (isolation.level = read_committed), so it never sees a half-sent batch.
 *  - AT-LEAST-ONCE: if we crash after Kafka committed but before the UPDATE, the batch is sent again on restart.
 *    The engine ignores duplicate NewOrders (by order ID), and duplicate cancels are harmless.
 *  - ONE RELAY: the fixed transactional ID makes Kafka "fence" (reject) the older producer when a second instance
 *    starts. For real failover use a lock (e.g. ShedLock), or Debezium reading the MySQL binlog instead of polling.
 *
 * SPEED: it doesn't sleep between polls, it is WOKEN by the commit that fills the outbox. While it sends one batch, the
 * next orders pile up and become the next batch. So batches grow by themselves when it gets busy, and a single order on
 * a quiet day doesn't wait for anything. The timer is only the safety net: for after a restart, or when Kafka was down.
 */
@Component
public class OutboxRelay implements DisposableBean {

    /** Published inside the transaction that writes a row, delivered after its commit. */
    record OutboxFilled() {
    }

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 500;

    private final OutboxRepository outbox;
    private final Clock clock;
    private final DefaultKafkaProducerFactory<String, String> producers;
    private final KafkaTemplate<String, String> kafka;
    private final OrderJourney journey;
    private final Traces traces;

    /** ONE thread, so two relays never overlap and the order is kept. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("outbox-relay").factory());
    private final AtomicBoolean asked = new AtomicBoolean();

    /**
     * Our own producer, not a bean. Setting spring.kafka.producer.transaction-id-prefix instead would make EVERY
     * producer and listener in this service transactional, and Boot would register a KafkaTransactionManager next
     * to the JPA one, leaving @Transactional ambiguous.
     */
    public OutboxRelay(OutboxRepository outbox, ProducerFactory<?, ?> defaults, Clock clock, OrderJourney journey,
                       Traces traces) {
        this.outbox = outbox;
        this.clock = clock;
        this.journey = journey;
        this.traces = traces;
        Map<String, Object> config = new HashMap<>(defaults.getConfigurationProperties()); // what application.yml says
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.TRANSACTION_TIMEOUT_CONFIG, 10_000);
        this.producers = new DefaultKafkaProducerFactory<>(config);
        this.producers.setTransactionIdPrefix("order-outbox-");
        this.kafka = new KafkaTemplate<>(producers);
    }

    /**
     * AFTER_COMMIT (the default phase) matters: woken any earlier, we would look for a row that nobody else can see yet,
     * find nothing, and go back to sleep.
     */
    @TransactionalEventListener
    void onFilled(OutboxFilled event) {
        wake();
    }

    @Scheduled(fixedDelayString = "${outbox.poll-interval-ms:500}")
    void wake() {
        if (asked.compareAndSet(false, true)) { // a thousand orders during one run need one more run, not a thousand
            worker.execute(this::relay);
        }
    }

    private void relay() {
        asked.set(false); // before reading: whoever commits from now on asks for another run
        List<OutboxMessage> batch;
        do {
            try {
                batch = outbox.findByPublishedAtIsNullOrderByIdAsc(Limit.of(BATCH));
                if (!batch.isEmpty()) publish(batch);
            } catch (RuntimeException e) {
                log.warn("outbox relay paused: {} (the timer will try again)", e.getMessage());
                return;
            }
        } while (batch.size() == BATCH);
    }

    private void publish(List<OutboxMessage> batch) {
        kafka.executeInTransaction(tx -> {
            batch.forEach(m -> tx.send(toRecord(m)));
            return null; // returning normally commits: it waits for every send, and fails if any of them failed
        });
        batch.stream().filter(m -> m.newOrderId() != null).forEach(m -> journey.linedUp(m.newOrderId(), m.createdAt()));
        outbox.markPublished(batch.stream().map(OutboxMessage::id).toList(), clock.instant());
    }

    private ProducerRecord<String, String> toRecord(OutboxMessage m) {
        ProducerRecord<String, String> record = new ProducerRecord<>(m.topic(), m.messageKey(), m.payload());
        String trace = traces.waited(m.traceParent(), m.createdAt());
        if (trace != null) {
            record.headers().add(Traces.HEADER, trace.getBytes(StandardCharsets.US_ASCII));
        }
        return record;
    }

    @Override
    public void destroy() {
        worker.close(); // lets the current run finish
        producers.destroy();
    }
}
