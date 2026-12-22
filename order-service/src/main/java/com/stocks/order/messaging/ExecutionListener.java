package com.stocks.order.messaging;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.EngineTimes;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Topics;
import com.stocks.order.metrics.OrderJourney;
import com.stocks.order.metrics.Traces;
import com.stocks.order.service.OrderStatusUpdater;
import com.stocks.order.service.TriggerService;
import com.stocks.order.service.TriggerService.Traded;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Consumes the engine's output. groupId "order-service": if we run 3 order-service instances, Kafka splits the
 * executions partitions among them (a consumer GROUP shares the work). A different group, e.g. the ledger in
 * Phase 4, gets its OWN full copy of every event. That's the difference between a queue and a log.
 *
 * Delivery is at-least-once: after a crash we may see an event again. OrderStatusUpdater is idempotent, so that's fine.
 *
 * In BATCHES, and with one thread per partition. One event at a time meant one database commit per event, and a commit
 * waits for the disk (a few milliseconds). That was the bottleneck of the whole exchange: at 100 orders per second this
 * class was already falling behind. A batch of 300 events needs the same one commit as a batch of 1.
 */
@Component
public class ExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(ExecutionListener.class);

    private final OrderStatusUpdater updater;
    private final TriggerService triggers;
    private final OrderJourney journey;
    private final Traces traces;

    public ExecutionListener(OrderStatusUpdater updater, TriggerService triggers, OrderJourney journey, Traces traces) {
        this.updater = updater;
        this.triggers = triggers;
        this.journey = journey;
        this.traces = traces;
    }

    /** An event together with the envelope it came in. */
    private record Received(EngineEvent event, ConsumerRecord<String, String> record) {
    }

    @KafkaListener(topics = Topics.EXECUTIONS, groupId = "order-service", batch = "true",
            concurrency = "" + Topics.PARTITIONS)
    public void onEvents(List<ConsumerRecord<String, String>> records) {
        Instant receivedAt = Instant.now();
        List<Received> batch = new ArrayList<>(records.size());
        Map<String, List<Traded>> trades = new LinkedHashMap<>(); // by symbol, oldest first
        for (ConsumerRecord<String, String> record : records) {
            EngineEvent event;
            try {
                event = MessageCodec.decodeEvent(record.value());
            } catch (RuntimeException poison) {
                log.error("skipping undecodable event at {}-{}: {}", record.partition(), record.offset(), poison.getMessage());
                continue;
            }
            batch.add(new Received(event, record));
            if (event instanceof TradeExecuted t) {
                trades.computeIfAbsent(t.symbol(), s -> new ArrayList<>())
                        .add(new Traded(t.pricePaise(), Instant.ofEpochMilli(record.timestamp())));
            }
        }
        updater.apply(batch.stream().map(Received::event).toList());
        trades.forEach(triggers::onTrades);
        batch.forEach(r -> measure(r, receivedAt)); // last: the journey ends when the trader can SEE the result
    }

    private void measure(Received r, Instant receivedAt) {
        traces.handled(r.record().headers(), "update order", receivedAt);
        switch (r.event()) {
            case TradeExecuted t -> journey.traded();
            case OrderUpdated u -> { // every new order ends with exactly one of these
                Header postmark = r.record().headers().lastHeader(EngineTimes.HEADER);
                journey.answered(u.orderId(), postmark == null ? null : EngineTimes.fromBytes(postmark.value()));
            }
        }
    }
}
