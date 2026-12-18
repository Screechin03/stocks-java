package com.stocks.ledger.messaging;

import com.stocks.contracts.FillRecorded;
import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.Side;
import com.stocks.contracts.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Tells the rest of the system about settled fills, with the outbox pattern from Phase 4.
 *
 * Simpler than order-service's OutboxRelay: no Kafka transaction, no strict order. There, a cancel overtaking its
 * order would be wrong. Here each fill stands alone and consumers store it under its ID, so "sent twice" and "sent in
 * another order" both end in the same result. Pay only for the guarantees you need.
 */
@Component
public class FillRelay {

    private static final Logger log = LoggerFactory.getLogger(FillRelay.class);
    private static final int BATCH = 500;

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;

    public FillRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${ledger.fill-relay-interval-ms:200}")
    public void relay() {
        List<FillRecorded> batch;
        do { // after a pause there may be thousands waiting: don't rest between full batches
            batch = unpublished();
            if (batch.isEmpty() || !publish(batch)) {
                return;
            }
            jdbc.sql("UPDATE fills SET published_at = CURRENT_TIMESTAMP(6) WHERE id IN (:ids)")
                    .param("ids", batch.stream().map(FillRecorded::fillId).toList())
                    .update();
        } while (batch.size() == BATCH);
    }

    private boolean publish(List<FillRecorded> batch) {
        try {
            CompletableFuture<?>[] sent = batch.stream()
                    .map(f -> kafka.send(Topics.FILLS, f.trader(), MessageCodec.encode(f)))
                    .toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(sent).get(30, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.warn("could not publish fills from {}: {} (will retry)", batch.getFirst().fillId(), e.getMessage());
            return false; // some may have arrived. Sending all of them again is harmless.
        }
    }

    private List<FillRecorded> unpublished() {
        return jdbc.sql("""
                        SELECT id, trade_id, order_id, owner, symbol, side, quantity, price_paise, created_at
                        FROM fills WHERE published_at IS NULL ORDER BY id LIMIT :limit""")
                .param("limit", BATCH)
                .query((rs, n) -> new FillRecorded(rs.getLong("id"), rs.getString("trade_id"), rs.getLong("order_id"),
                        rs.getString("owner"), rs.getString("symbol"), Side.valueOf(rs.getString("side")),
                        rs.getLong("quantity"), rs.getLong("price_paise"),
                        rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
    }
}
