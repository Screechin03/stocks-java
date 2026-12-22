package com.stocks.engineservice;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.Topics;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import com.stocks.engineservice.Stopwatch.Postmark;
import com.stocks.replay.EngineState;
import com.stocks.replay.PartitionEngine;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Kafka in → engine → Kafka out.
 *
 * THREADING: `concurrency` consumer threads; Kafka gives each partition to exactly one of them. Each partition has
 * its own PartitionEngine, so no engine is ever touched by two threads. More partitions → more parallelism;
 * one symbol → always one partition → always one thread (strict ordering).
 *
 * RECOVERY: books live only in memory. When this instance is assigned a partition (startup, or a rebalance moved it
 * here), we first rebuild: load the newest snapshot, then a separate, plain consumer reads the commands between the
 * snapshot and our committed offset into that engine. The resulting events are thrown away, because they were
 * published before. Then the normal listener continues at the committed offset. This is correct only because the
 * engine is deterministic. No usable snapshot? Replay from offset 0: slower, same result.
 *
 * SNAPSHOTS: without them a restart takes longer every day the exchange runs. Every `engine.snapshot-every` commands
 * the consumer thread writes one, so a restart never replays much more than that.
 *
 * (Phase 3 did this with the listener itself, by seeking to 0. Two problems: every replayed record got its own
 * transaction, ~600 per second; and each one committed its offset, moving the committed offset BACKWARDS. A crash
 * during a replay then made the engine publish old events again.)
 *
 * FAST TAKEOVER: after a crash Kafka keeps the dead consumer's partitions reserved until its session times out, 45 s by
 * default, and nothing trades meanwhile. With a fixed group.instance.id ("static membership") the restarted process is
 * recognised as the same member and gets them back immediately. Only if it does NOT come back do the 10 s count.
 *
 * EXACTLY-ONCE (Kafka → Kafka): spring.kafka.producer.transaction-id-prefix is set, so each polled BATCH runs in one
 * Kafka transaction: the events we send AND the consumer offset commit succeed or fail together. Our books are not part of
 * that transaction. If it fails, StartOver throws them away.
 */
@Component
public class OrderCommandListener implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(OrderCommandListener.class);
    static final String LISTENER_ID = "order-commands";
    private static final int SNAPSHOT_LEVELS = 10;

    private final KafkaTemplate<String, String> kafka;
    private final ConsumerFactory<String, String> consumers;
    private final BookSnapshots snapshots;
    private final EngineStateStore states;
    private final int snapshotEvery;
    private final Stopwatch stopwatch;

    /** One engine per partition. Only the consumer thread that owns the partition touches it. */
    private final Map<Integer, PartitionEngine> engines = new ConcurrentHashMap<>();
    /** Commands handled since the last snapshot, per partition. */
    private final Map<Integer, Integer> sinceSnapshot = new ConcurrentHashMap<>();

    public OrderCommandListener(KafkaTemplate<String, String> kafka, ConsumerFactory<String, String> consumers,
                                BookSnapshots snapshots, EngineStateStore states,
                                @Value("${engine.snapshot-every}") int snapshotEvery, Stopwatch stopwatch) {
        this.kafka = kafka;
        this.consumers = consumers;
        this.snapshots = snapshots;
        this.states = states;
        this.snapshotEvery = snapshotEvery;
        this.stopwatch = stopwatch;
    }

    @KafkaListener(id = LISTENER_ID, groupId = "matching-engine", topics = Topics.ORDERS,
            concurrency = "${engine.consumer-threads}", batch = "true",
            properties = {"group.instance.id=${engine.instance-id}", "session.timeout.ms=10000"})
    public void onCommands(List<ConsumerRecord<String, String>> batch) {
        Instant now = Instant.now();
        long receivedAt = now.getEpochSecond() * 1_000_000 + now.getNano() / 1_000;
        Map<String, PartitionEngine> touched = new HashMap<>();
        Map<Integer, Long> nextOffsets = new HashMap<>();
        for (ConsumerRecord<String, String> record : batch) {
            PartitionEngine engine = engines.get(record.partition());
            if (engine == null) {
                throw new IllegalStateException("no books for partition " + record.partition() + ", they must be rebuilt first");
            }
            decode(record).ifPresent(command -> {
                long start = System.nanoTime();
                List<EngineEvent> events = engine.handle(command);
                Postmark postmark = stopwatch.stamp(record, receivedAt, System.nanoTime() - start);
                for (EngineEvent event : events) {
                    // Key = symbol: all events for a symbol land in one partition of "executions", in order.
                    kafka.send(postmark.on(new ProducerRecord<>(Topics.EXECUTIONS, event.symbol(), MessageCodec.encode(event))));
                }
                touched.put(command.symbol(), engine);
            });
            nextOffsets.put(record.partition(), record.offset() + 1);
            sinceSnapshot.merge(record.partition(), 1, Integer::sum);
        }
        // Between two batches, never in the middle of one: this is the state that belongs to the offset being committed.
        nextOffsets.forEach((partition, nextOffset) -> {
            if (sinceSnapshot.get(partition) >= snapshotEvery) {
                states.save(partition, engines.get(partition).state(nextOffset));
                sinceSnapshot.put(partition, 0);
            }
        });
        touched.forEach((symbol, engine) -> snapshots.put(engine.snapshot(symbol, SNAPSHOT_LEVELS)));
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        assignments.forEach((tp, committedOffset) -> engines.put(tp.partition(), rebuild(tp, committedOffset)));
    }

    /** Runs on the consumer thread, so no new command can arrive for this partition until we are done. */
    private PartitionEngine rebuild(TopicPartition tp, long until) {
        long started = System.nanoTime();
        Optional<EngineState> snapshot = states.load(tp.partition(), until);
        PartitionEngine engine = snapshot.map(PartitionEngine::new).orElseGet(PartitionEngine::new);
        long from = snapshot.map(EngineState::nextOffset).orElse(0L);
        int replayed = 0;
        Properties neverCommit = new Properties();
        neverCommit.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        try (Consumer<String, String> reader =
                     consumers.createConsumer("matching-engine-replay", "replay", tp.toString(), neverCommit)) {
            reader.assign(List.of(tp)); // assign, not subscribe: just read, without joining a group
            long oldest = reader.beginningOffsets(List.of(tp)).get(tp);
            if (oldest > from) {
                // Wrong books are worse than no books: an order we forgot would stay unmatched with its money held.
                throw new IllegalStateException(tp + " starts at offset " + oldest + " but we need it from " + from);
            }
            reader.seek(tp, from);
            while (reader.position(tp) < until) {
                for (ConsumerRecord<String, String> record : reader.poll(Duration.ofSeconds(1))) {
                    if (record.offset() >= until) break;
                    decode(record).ifPresent(engine::handle); // events ignored: they are already in "executions"
                    replayed++;
                }
            }
        }
        sinceSnapshot.put(tp.partition(), replayed);
        engine.symbols().forEach(s -> snapshots.put(engine.snapshot(s, SNAPSHOT_LEVELS)));
        log.info("{} rebuilt from {} plus {} commands up to offset {} in {} ms; now live", tp,
                snapshot.isPresent() ? "the snapshot at offset " + from : "nothing", replayed, until,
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

    /** After a failed commit, see StartOver. From now on it is impossible to match anything against the wrong books. */
    void distrust(int partition) {
        PartitionEngine gone = engines.remove(partition);
        if (gone != null) {
            snapshots.removeAll(gone.symbols());
        }
    }

    @Override
    public void onPartitionsRevoked(Collection<TopicPartition> revoked) {
        for (TopicPartition tp : revoked) {
            distrust(tp.partition());
            log.info("revoked {}: its books now belong to another consumer", tp);
        }
    }
}
