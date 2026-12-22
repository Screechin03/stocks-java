package com.stocks.history.past;

import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.Topics;
import com.stocks.replay.EngineState;
import com.stocks.replay.PartitionEngine;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads every order ever placed, lets its own engines process them, and writes down a checkpoint now and then.
 *
 * The exchange doesn't know this exists. That is the beauty of a log: a question nobody thought of on day one ("what did
 * the book look like last Tuesday?") gets its own reader, which starts at the very first order and catches up.
 *
 * WHERE DO WE CONTINUE AFTER A RESTART? Not at the offset Kafka remembers for our group, but a little before it, at the one
 * inside our newest checkpoint. State and position are stored together, so they can't disagree. The orders in between are
 * processed again, with the same result.
 */
@Component
class Recorder implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(Recorder.class);
    /** Getting to a moment never replays more than this many commands: a few milliseconds. */
    static final int EVERY = 1_000;

    private static final class Tape {
        final PartitionEngine engine;
        long nextOffset;
        int since;

        Tape(PartitionEngine engine, long nextOffset) {
            this.engine = engine;
            this.nextOffset = nextOffset;
        }
    }

    private final Checkpoints checkpoints;
    private final Map<Integer, Tape> tapes = new HashMap<>(); // one consumer thread: no locks needed

    Recorder(Checkpoints checkpoints) {
        this.checkpoints = checkpoints;
    }

    @KafkaListener(topics = Topics.ORDERS, groupId = "time-machine", batch = "true", properties = "max.poll.records=5000")
    void onCommands(List<ConsumerRecord<String, String>> batch) {
        for (ConsumerRecord<String, String> record : batch) {
            Tape tape = tapes.get(record.partition());
            if (record.offset() < tape.nextOffset) {
                continue; // Cassandra was down in the middle of this batch, and here it comes again
            }
            if (tape.since >= EVERY) {
                checkpoints.save(record.partition(), tape.engine.state(tape.nextOffset));
                tape.since = 0;
            }
            OrderCommand command = read(record);
            if (command != null) {
                if (!tape.engine.symbols().contains(command.symbol())) {
                    checkpoints.opened(command.symbol(), record.partition(), Instant.ofEpochMilli(record.timestamp()));
                }
                tape.engine.handle(command);
            }
            tape.nextOffset = record.offset() + 1;
            tape.since++;
        }
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        assignments.forEach((tp, committed) -> {
            EngineState newest = checkpoints.before(tp.partition(), committed).orElse(null);
            Tape tape = newest == null ? new Tape(new PartitionEngine(), 0) : new Tape(new PartitionEngine(newest), newest.nextOffset());
            tapes.put(tp.partition(), tape);
            callback.seek(tp.topic(), tp.partition(), tape.nextOffset);
            log.info("{}: recording from offset {}", tp, tape.nextOffset);
        });
    }

    static OrderCommand read(ConsumerRecord<String, String> record) {
        try {
            return MessageCodec.decodeCommand(record.value());
        } catch (RuntimeException unreadable) {
            return null; // the engine skipped it too
        }
    }
}
