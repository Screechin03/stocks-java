package com.stocks.ledger.messaging;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Topics;
import com.stocks.ledger.domain.LedgerService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Settles trades and releases holds from the engine's events.
 *
 * Its own consumer group ("ledger") = its own bookmark in the executions log. It reads every event independently
 * of order-service, and started from the very beginning the first time it ran.
 *
 * AT-LEAST-ONCE + IDEMPOTENT: the offset is committed only after the database transaction commits. Crash in
 * between → the event comes again → journal_entries.reference is UNIQUE → the second attempt is a no-op.
 * The journal IS the dedupe table; no separate "processed events" table needed.
 */
@Component
public class ExecutionsConsumer {

    private static final Logger log = LoggerFactory.getLogger(ExecutionsConsumer.class);

    private final LedgerService ledger;

    public ExecutionsConsumer(LedgerService ledger) {
        this.ledger = ledger;
    }

    @KafkaListener(topics = Topics.EXECUTIONS, groupId = "ledger")
    public void onEvent(ConsumerRecord<String, String> record) {
        EngineEvent event;
        try {
            event = MessageCodec.decodeEvent(record.value());
        } catch (RuntimeException e) {
            throw new UnreadableEventException(e); // money events are never silently skipped: off to the DLT
        }
        switch (event) {
            case TradeExecuted t -> {
                if (!ledger.settle(t)) log.info("trade {} already settled, skipping duplicate", t.tradeId());
            }
            case OrderUpdated u -> {
                if (u.releasedQuantity() > 0) ledger.release(u.orderId(), u.releasedQuantity());
            }
        }
    }

    public static class UnreadableEventException extends RuntimeException {
        public UnreadableEventException(Throwable cause) {
            super(cause);
        }
    }
}
