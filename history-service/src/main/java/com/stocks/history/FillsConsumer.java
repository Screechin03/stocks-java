package com.stocks.history;

import com.stocks.contracts.FillRecorded;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import org.apache.kafka.clients.admin.NewTopic;

import java.util.ArrayList;
import java.util.List;

/** Copies fills from Kafka to Cassandra. At-least-once delivery + upserts = every fill is there exactly once. */
@Component
public class FillsConsumer {

    private static final Logger log = LoggerFactory.getLogger(FillsConsumer.class);

    private final FillStore store;

    public FillsConsumer(FillStore store) {
        this.store = store;
    }

    @KafkaListener(topics = Topics.FILLS, groupId = "history", batch = "true")
    public void onFills(List<ConsumerRecord<String, String>> batch) {
        List<FillRecorded> fills = new ArrayList<>(batch.size());
        for (ConsumerRecord<String, String> record : batch) {
            try {
                fills.add(MessageCodec.decodeFill(record.value()));
            } catch (RuntimeException unreadable) {
                // The ledger still has the original; this is only a copy for reading.
                log.error("skipping unreadable fill at {}-{}: {}", record.partition(), record.offset(), unreadable.getMessage());
            }
        }
        store.save(fills);
    }

    @Configuration
    static class Config {

        @Bean
        NewTopic fillsTopic() { // whoever starts first creates it
            return TopicBuilder.name(Topics.FILLS).partitions(Topics.PARTITIONS).replicas(1).build();
        }

        /**
         * Cassandra down? Wait and try the same batch again, for as long as it takes. Spring's default gives up after
         * ten quick attempts and SKIPS the records: a silent hole in somebody's history. Nothing else is blocked
         * meanwhile, and Kafka keeps the fills for us. The error handler keeps polling, so we stay in the group.
         */
        @Bean
        CommonErrorHandler keepTrying() {
            return new DefaultErrorHandler(new FixedBackOff(2_000L, FixedBackOff.UNLIMITED_ATTEMPTS));
        }
    }
}
