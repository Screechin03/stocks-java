package com.stocks.ledger.messaging;

import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.ShortChanged;
import com.stocks.contracts.Topics;
import com.stocks.ledger.domain.ShortPosition;
import com.stocks.ledger.domain.ShortRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Tells the order service what must be bought back, and at which price.
 *
 * An outbox for STATE: the row itself is the message. Five changes within 200 ms become one message, the latest, because
 * nobody needs the four in between. FillRelay can't do that: every single fill counts.
 */
@Component
public class ShortRelay {

    private static final Logger log = LoggerFactory.getLogger(ShortRelay.class);

    private final ShortRepository shorts;
    private final KafkaTemplate<String, String> kafka;

    public ShortRelay(ShortRepository shorts, KafkaTemplate<String, String> kafka) {
        this.shorts = shorts;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${ledger.short-relay-interval-ms:200}")
    public void relay() {
        List<ShortPosition> changed = shorts.unpublished();
        if (changed.isEmpty()) {
            return;
        }
        try {
            CompletableFuture.allOf(changed.stream()
                    .map(s -> new ShortChanged(s.owner(), s.symbol(), s.quantity() - s.closing(), s.limitPaise(), s.version()))
                    .map(c -> kafka.send(Topics.SHORTS, c.key(), MessageCodec.encode(c)))
                    .toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
            shorts.published(changed);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("could not publish {} short positions: {} (will retry)", changed.size(), e.getMessage());
        }
    }
}
