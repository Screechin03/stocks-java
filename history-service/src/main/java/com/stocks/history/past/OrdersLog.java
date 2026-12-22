package com.stocks.history.past;

import com.stocks.contracts.Topics;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndTimestamp;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** The orders topic as a book you can open at any page. */
@Component
class OrdersLog {

    private final ConsumerFactory<String, String> consumers;

    OrdersLog(ConsumerFactory<String, String> consumers) {
        this.consumers = consumers;
    }

    Reader open(int partition) {
        return new Reader(partition);
    }

    /** For one request and one thread. Belongs to no consumer group, so reading changes nothing for anybody. */
    final class Reader implements AutoCloseable {

        private final TopicPartition tp;
        private final Consumer<String, String> consumer;
        private final ArrayDeque<ConsumerRecord<String, String>> fetched = new ArrayDeque<>();
        private final long end;

        private Reader(int partition) {
            tp = new TopicPartition(Topics.ORDERS, partition);
            Properties settings = new Properties();
            settings.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
            settings.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, "2000");
            settings.put(ConsumerConfig.MAX_PARTITION_FETCH_BYTES_CONFIG, "262144"); // we jump around: fetch little ahead
            consumer = consumers.createConsumer("time-machine-reader", "reader", "", settings);
            consumer.assign(List.of(tp));
            end = consumer.endOffsets(List.of(tp)).get(tp);
        }

        /** The first command placed at or after this time. Kafka keeps a small index from time to offset for this. */
        long offsetAt(Instant time) {
            OffsetAndTimestamp found = consumer.offsetsForTimes(Map.of(tp, time.toEpochMilli())).get(tp);
            return found == null ? end : found.offset();
        }

        void goTo(long offset) {
            fetched.clear();
            consumer.seek(tp, offset);
        }

        /** The next command before {@code until}, or null. Offsets can have gaps: Kafka uses some for its own notes. */
        ConsumerRecord<String, String> next(long until) {
            while (fetched.isEmpty()) {
                if (consumer.position(tp) >= Math.min(until, end)) {
                    return null;
                }
                ConsumerRecords<String, String> more = consumer.poll(Duration.ofSeconds(1));
                more.forEach(fetched::add);
            }
            return fetched.peek().offset() < until ? fetched.poll() : null;
        }

        long end() {
            return end;
        }

        @Override
        public void close() {
            consumer.close();
        }
    }
}
