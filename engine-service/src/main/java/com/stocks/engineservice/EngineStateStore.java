package com.stocks.engineservice;

import com.stocks.contracts.Topics;
import com.stocks.replay.EngineState;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Keeps the latest snapshot of every partition in Kafka itself, in the COMPACTED topic "engine-snapshots": Kafka
 * deletes a record once a newer one with the same key exists. Key = partition number, so it behaves like a small table.
 *
 * Why not a file on disk? Because a partition can move to another machine, and the file wouldn't move with it.
 * And there is a bigger reason: {@link #save} joins the Kafka transaction of the current batch. The events, the
 * consumer offset and the snapshot become visible together or not at all, so a snapshot can never claim more than
 * what was really published.
 */
@Component
class EngineStateStore {

    private static final Logger log = LoggerFactory.getLogger(EngineStateStore.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_CHARS = 7_000_000; // below max.request.size in application.yml

    private final KafkaTemplate<String, String> kafka;
    private final ConsumerFactory<String, String> consumers;

    EngineStateStore(KafkaTemplate<String, String> kafka, ConsumerFactory<String, String> consumers) {
        this.kafka = kafka;
        this.consumers = consumers;
    }

    /** Call inside the listener's transaction. */
    void save(int partition, EngineState state) {
        String json = JSON.writeValueAsString(state);
        if (json.length() > MAX_CHARS) {
            // Sending it would fail the transaction and stop trading. A missing snapshot only makes a restart slower.
            log.error("snapshot of partition {} is too big ({} chars), keeping the previous one", partition, json.length());
            return;
        }
        // Same partition number as in "orders": whoever needs it knows exactly where to look.
        kafka.send(Topics.ENGINE_SNAPSHOTS, partition, Integer.toString(partition), json);
        log.info("snapshot of partition {} at offset {}: {} chars", partition, state.nextOffset(), json.length());
    }

    /** The newest snapshot we can use to resume at {@code committed}, if there is one. */
    Optional<EngineState> load(int partition, long committed) {
        TopicPartition tp = new TopicPartition(Topics.ENGINE_SNAPSHOTS, partition);
        EngineState best = null;
        try (Consumer<String, String> reader = consumers.createConsumer("matching-engine-replay", "snapshot", tp.toString())) {
            reader.assign(List.of(tp));
            reader.seekToBeginning(List.of(tp));
            long end = reader.endOffsets(List.of(tp)).get(tp);
            while (reader.position(tp) < end) {
                for (ConsumerRecord<String, String> record : reader.poll(Duration.ofSeconds(1))) {
                    EngineState state = read(record);
                    // Ahead of the committed offset? Then somebody moved the group's offset back by hand.
                    if (state != null && state.nextOffset() <= committed) {
                        best = state;
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private static EngineState read(ConsumerRecord<String, String> record) {
        try {
            EngineState state = JSON.readValue(record.value(), EngineState.class);
            if (state.format() == EngineState.FORMAT) {
                return state;
            }
            log.warn("ignoring snapshot at {} in format {}", record.offset(), state.format());
        } catch (RuntimeException unreadable) {
            log.warn("ignoring unreadable snapshot at {}: {}", record.offset(), unreadable.getMessage());
        }
        return null; // a snapshot is only a shortcut: without it we replay more
    }
}
