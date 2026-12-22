package com.stocks.ledger.messaging;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Topics;
import com.stocks.ledger.domain.LedgerService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Settles trades and releases holds from the engine's events.
 *
 * Its own consumer group ("ledger") = its own bookmark in the executions log. It reads every event independently
 * of order-service, and started from the very beginning the first time it ran.
 *
 * AT-LEAST-ONCE + IDEMPOTENT: the offset is committed only after the database transaction commits. Crash in
 * between → the event comes again → journal_entries.reference is UNIQUE → the second attempt is a no-op.
 * The journal IS the dedupe table; no separate "processed events" table needed.
 *
 * In BATCHES: everything that is waiting is settled in one transaction. The catch is that one bad event would then fail
 * all its neighbours. So if a batch fails, its events are done again one at a time, and only the guilty one is reported.
 */
@Component
public class ExecutionsConsumer {

    private static final Logger log = LoggerFactory.getLogger(ExecutionsConsumer.class);

    private final LedgerService ledger;
    private final Traces traces;

    public ExecutionsConsumer(LedgerService ledger, Traces traces) {
        this.ledger = ledger;
        this.traces = traces;
    }

    @KafkaListener(topics = Topics.EXECUTIONS, groupId = "ledger", batch = "true", concurrency = "" + Topics.PARTITIONS)
    public void onEvents(List<ConsumerRecord<String, String>> batch) {
        Instant receivedAt = Instant.now();
        try {
            ledger.apply(batch.stream().map(ExecutionsConsumer::decode).toList());
        } catch (RuntimeException e) {
            log.warn("a batch of {} failed, doing them one by one: {}", batch.size(), e.getMessage());
            oneByOne(batch);
        }
        batch.forEach(r -> traces.handled(r.headers(), "settle", receivedAt));
    }

    private void oneByOne(List<ConsumerRecord<String, String>> batch) {
        for (ConsumerRecord<String, String> record : batch) {
            try {
                ledger.apply(List.of(decode(record)));
            } catch (RuntimeException e) {
                // Says exactly WHICH one failed: those before it are done, those after it come again.
                throw new BatchListenerFailedException("could not settle " + record.value(), e, record);
            }
        }
    }

    private static EngineEvent decode(ConsumerRecord<String, String> record) {
        try {
            return MessageCodec.decodeEvent(record.value());
        } catch (RuntimeException e) {
            throw new UnreadableEventException(e); // money events are never silently skipped: off to the DLT
        }
    }

    public static class UnreadableEventException extends RuntimeException {
        public UnreadableEventException(Throwable cause) {
            super(cause);
        }
    }
}
