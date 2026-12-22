package com.stocks.order.messaging;

import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.ShortChanged;
import com.stocks.contracts.Topics;
import com.stocks.order.service.TriggerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Real-time risk check, split between the two services that can each do a part of it. The ledger knows what is owed and
 * what secures it, so it works out the dangerous price. This service sees every trade and can place orders, so it waits
 * for that price. Neither calls the other: the ledger would depend on a service that already depends on the ledger.
 */
@Component
public class ShortsListener {

    private static final Logger log = LoggerFactory.getLogger(ShortsListener.class);

    private final TriggerService triggers;

    public ShortsListener(TriggerService triggers) {
        this.triggers = triggers;
    }

    @KafkaListener(topics = Topics.SHORTS, groupId = "order-service-shorts")
    public void onChange(String message) {
        ShortChanged change;
        try {
            change = MessageCodec.decodeShort(message);
        } catch (RuntimeException poison) {
            log.error("skipping an undecodable short position: {}", poison.getMessage());
            return;
        }
        triggers.guard(change);
    }
}
