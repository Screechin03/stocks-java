package com.stocks.engineservice;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Kafka in → engine → Kafka out.
 *
 * THREADING: `concurrency` consumer threads; Kafka gives each partition to exactly one of them. Each partition has
 * its own PartitionEngine, so no engine is ever touched by two threads. More partitions → more parallelism;
 * one symbol → always one partition → always one thread (strict ordering).
 *
 * RECOVERY: books live only in memory. When this instance is assigned a partition (startup, or a rebalance
 * moved it here), we build a FRESH engine and replay the partition's commands from offset 0. Replay is correct
 * only because the engine is deterministic. Commands below the committed offset were already published before,
 * so during replay we rebuild state silently and publish nothing; from the committed offset on, we're live.
 *
 * EXACTLY-ONCE (Kafka → Kafka): spring.kafka.producer.transaction-id-prefix is set, so each record runs in a Kafka
 * transaction: the events we send AND the consumer offset commit succeed or fail together.
 */
@Component
public class OrderCommandListener implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(OrderCommandListener.class);
    static final String LISTENER_ID = "order-commands";
    private static final int SNAPSHOT_LEVELS = 10;

    private final KafkaTemplate<String, String> kafka;
    private final BookSnapshots snapshots;
    private final Map<Integer, PartitionState> partitions = new ConcurrentHashMap<>();

    /** Per-partition state. Only the consumer thread that owns the partition touches it. */
    private static final class PartitionState {
        final PartitionEngine engine = new PartitionEngine();
        final long replayUntil; // offsets below this were already published before (= committed offset)

        PartitionState(long replayUntil) {
            this.replayUntil = replayUntil;
        }
    }

    public OrderCommandListener(KafkaTemplate<String, String> kafka, BookSnapshots snapshots) {
        this.kafka = kafka;
        this.snapshots = snapshots;
    }

    @KafkaListener(id = LISTENER_ID, groupId = "matching-engine", topics = Topics.ORDERS,
            concurrency = "${engine.consumer-threads}")
    public void onCommand(ConsumerRecord<String, String> record) {
        PartitionState partition = partitions.get(record.partition());

        OrderCommand command;
        try {
            command = MessageCodec.decodeCommand(record.value());
        } catch (RuntimeException poison) {
            // A "poison pill" message we can't even parse. Skip it (and alert on this log line); retrying forever
            // would block every later order on this partition.
            log.error("skipping undecodable message at {}-{}: {}", record.partition(), record.offset(), poison.getMessage());
            return;
        }

        List<EngineEvent> events = partition.engine.handle(command);
        snapshots.put(partition.engine.snapshot(command.symbol(), SNAPSHOT_LEVELS));

        if (record.offset() >= partition.replayUntil) {
            for (EngineEvent event : events) {
                // Key = symbol: all events for a symbol land in one partition of "executions", in order.
                kafka.send(Topics.EXECUTIONS, event.symbol(), MessageCodec.encode(event));
            }
        } else if (record.offset() == partition.replayUntil - 1) {
            log.info("partition {} rebuilt by replaying {} commands; now live", record.partition(), partition.replayUntil);
        }
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        assignments.forEach((tp, committedOffset) -> {
            partitions.put(tp.partition(), new PartitionState(committedOffset));
            log.info("assigned {}: replaying offsets [0, {}) to rebuild its books", tp, committedOffset);
        });
        callback.seekToBeginning(assignments.keySet());
    }

    @Override
    public void onPartitionsRevoked(Collection<TopicPartition> revoked) {
        for (TopicPartition tp : revoked) {
            PartitionState gone = partitions.remove(tp.partition());
            if (gone != null) {
                snapshots.removeAll(gone.engine.symbols());
            }
            log.info("revoked {}: its books now belong to another consumer", tp);
        }
    }
}
