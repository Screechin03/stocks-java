package com.stocks.engineservice;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.Topics;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Kafka in → engine → Kafka out.
 *
 * THREADING: `concurrency` consumer threads; Kafka gives each partition to exactly one of them. Each partition has
 * its own PartitionEngine, so no engine is ever touched by two threads. More partitions → more parallelism;
 * one symbol → always one partition → always one thread (strict ordering).
 *
 * RECOVERY: books live only in memory. When this instance is assigned a partition (startup, or a rebalance moved it
 * here), we first rebuild: a separate, plain consumer reads the partition from offset 0 up to our committed offset
 * into a FRESH engine, and the resulting events are thrown away, because they were published before. Then the normal
 * listener continues at the committed offset. This is correct only because the engine is deterministic.
 *
 * (Phase 3 did this with the listener itself, by seeking to 0. Two problems: every replayed record got its own
 * transaction, ~600 per second; and each one committed its offset, moving the committed offset BACKWARDS. A crash
 * during a replay then made the engine publish old events again.)
 *
 * EXACTLY-ONCE (Kafka → Kafka): spring.kafka.producer.transaction-id-prefix is set, so each polled BATCH runs in one
 * Kafka transaction: the events we send AND the consumer offset commit succeed or fail together.
 */
@Component
public class OrderCommandListener implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(OrderCommandListener.class);
    static final String LISTENER_ID = "order-commands";
    private static final int SNAPSHOT_LEVELS = 10;

    private final KafkaTemplate<String, String> kafka;
    private final ConsumerFactory<String, String> consumers;
    private final BookSnapshots snapshots;

    /** One engine per partition. Only the consumer thread that owns the partition touches it. */
    private final Map<Integer, PartitionEngine> engines = new ConcurrentHashMap<>();

    public OrderCommandListener(KafkaTemplate<String, String> kafka, ConsumerFactory<String, String> consumers,
                                BookSnapshots snapshots) {
        this.kafka = kafka;
        this.consumers = consumers;
        this.snapshots = snapshots;
    }

    @KafkaListener(id = LISTENER_ID, groupId = "matching-engine", topics = Topics.ORDERS,
            concurrency = "${engine.consumer-threads}", batch = "true")
    public void onCommands(List<ConsumerRecord<String, String>> batch) {
        Map<String, PartitionEngine> touched = new ConcurrentHashMap<>();
        for (ConsumerRecord<String, String> record : batch) {
            PartitionEngine engine = engines.get(record.partition());
            decode(record).ifPresent(command -> {
                for (EngineEvent event : engine.handle(command)) {
                    // Key = symbol: all events for a symbol land in one partition of "executions", in order.
                    kafka.send(Topics.EXECUTIONS, event.symbol(), MessageCodec.encode(event));
                }
                touched.put(command.symbol(), engine);
            });
        }
        touched.forEach((symbol, engine) -> snapshots.put(engine.snapshot(symbol, SNAPSHOT_LEVELS)));
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        assignments.forEach((tp, committedOffset) -> engines.put(tp.partition(), rebuild(tp, committedOffset)));
    }

    /** Runs on the consumer thread, so no new command can arrive for this partition until we are done. */
    private PartitionEngine rebuild(TopicPartition tp, long until) {
        long started = System.nanoTime();
        PartitionEngine engine = new PartitionEngine();
        Set<String> symbols = new HashSet<>();
        Properties neverCommit = new Properties();
        neverCommit.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        try (Consumer<String, String> reader =
                     consumers.createConsumer("matching-engine-replay", "replay", tp.toString(), neverCommit)) {
            reader.assign(List.of(tp)); // assign, not subscribe: just read, without joining a group
            reader.seekToBeginning(List.of(tp));
            while (reader.position(tp) < until) {
                for (ConsumerRecord<String, String> record : reader.poll(Duration.ofSeconds(1))) {
                    if (record.offset() >= until) break;
                    decode(record).ifPresent(command -> {
                        engine.handle(command); // events ignored: they are already in "executions"
                        symbols.add(command.symbol());
                    });
                }
            }
        }
        symbols.forEach(s -> snapshots.put(engine.snapshot(s, SNAPSHOT_LEVELS)));
        log.info("{} rebuilt from offsets [0, {}) in {} ms; now live", tp, until,
                (System.nanoTime() - started) / 1_000_000);
        return engine;
    }

    private static Optional<OrderCommand> decode(ConsumerRecord<String, String> record) {
        try {
            return Optional.of(MessageCodec.decodeCommand(record.value()));
        } catch (RuntimeException poison) {
            // A "poison pill" message we can't even parse. Skip it (and alert on this log line); retrying forever
            // would block every later order on this partition.
            log.error("skipping undecodable message at {}-{}: {}", record.partition(), record.offset(), poison.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void onPartitionsRevoked(Collection<TopicPartition> revoked) {
        for (TopicPartition tp : revoked) {
            PartitionEngine gone = engines.remove(tp.partition());
            if (gone != null) {
                snapshots.removeAll(gone.symbols());
            }
            log.info("revoked {}: its books now belong to another consumer", tp);
        }
    }
}
