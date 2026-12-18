package com.stocks.order.service;

import com.stocks.order.ledger.LedgerClient;
import com.stocks.order.ledger.LedgerClient.LedgerUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * Releases holds whose order was never saved.
 *
 * Why it's needed: a TIMEOUT IS NOT A FAILURE, it's "I don't know". If the ledger commits the hold but its reply is
 * late, the trader sees a 503 while their money is reserved for an order that doesn't exist. The same happens if this
 * process dies between the two steps. Because the intent is in MySQL, the clean-up survives a restart.
 */
@Component
public class HoldSweeper {

    private static final Logger log = LoggerFactory.getLogger(HoldSweeper.class);

    private final OrderStore store;
    private final LedgerClient ledger;
    private final Clock clock;
    private final Duration abandonedAfter;

    public HoldSweeper(OrderStore store, LedgerClient ledger, Clock clock,
                       @Value("${ledger.abandoned-after:10s}") Duration abandonedAfter) {
        this.store = store;
        this.ledger = ledger;
        this.clock = clock;
        this.abandonedAfter = abandonedAfter;
    }

    @Scheduled(fixedDelayString = "${ledger.sweep-interval-ms:2000}")
    public void sweep() {
        for (long orderId : store.abandonedHolds(clock.instant().minus(abandonedAfter))) {
            // Claim first: from here on a very slow request can't save this order any more (insertWithCommand fails).
            if (!store.claimAbandonedHold(orderId)) {
                continue; // it was saved after all, between our query and now
            }
            try {
                ledger.releaseHold(orderId);
            } catch (LedgerUnavailableException e) {
                log.warn("hold for abandoned order {} not released yet: {} (will retry)", orderId, e.getMessage());
                return;
            }
            store.forgetHold(orderId);
            log.info("released the hold of abandoned order {}", orderId);
        }
    }
}
