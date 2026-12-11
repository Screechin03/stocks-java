package com.stocks.order.messaging;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Topics;
import com.stocks.order.service.OrderStatusUpdater;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes the engine's output. groupId "order-service": if we run 3 order-service instances, Kafka splits the
 * executions partitions among them (a consumer GROUP shares the work). A different group, e.g. the ledger in
 * Phase 4, gets its OWN full copy of every event. That's the difference between a queue and a log.
 *
 * Delivery is at-least-once: after a crash we may see an event again. OrderStatusUpdater is idempotent, so that's fine.
 */
@Component
public class ExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(ExecutionListener.class);

    private final OrderStatusUpdater updater;

    public ExecutionListener(OrderStatusUpdater updater) {
        this.updater = updater;
    }

    @KafkaListener(topics = Topics.EXECUTIONS, groupId = "order-service")
    public void onEvent(ConsumerRecord<String, String> record) {
        EngineEvent event;
        try {
            event = MessageCodec.decodeEvent(record.value());
        } catch (RuntimeException poison) {
            log.error("skipping undecodable event at {}-{}: {}", record.partition(), record.offset(), poison.getMessage());
            return;
        }
        updater.apply(event);
    }
}
