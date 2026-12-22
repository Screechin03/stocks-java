package com.stocks.options.deals;

import com.stocks.options.deals.DealStore.Settlement;
import com.stocks.options.market.Contract;
import com.stocks.options.market.Spot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Instant;
import java.util.OptionalLong;

/**
 * At expiry every holder gets what the option is worth at that moment: max(0, S - K) for a call. In cash, from the
 * exchange; nothing is delivered. In this order, and each step can be repeated:
 *
 *  1. wait until no deal in it is PENDING: a deal that lands after the payout would never be paid;
 *  2. write down the price of the underlying (the "fixing"), once;
 *  3. ask the ledger to pay everybody who holds it. It pays each holder once, whatever happens;
 *  4. note that it's done.
 *
 * Real exchanges fix with an average of the last half hour, so that nobody can push the price in the last second. We
 * take the first price we see after expiry, which is easier to push. A limit worth knowing.
 */
@Component
class Settler {

    private static final Logger log = LoggerFactory.getLogger(Settler.class);

    private final DealStore store;
    private final Ledger ledger;
    private final Spot spot;
    private final Clock clock;

    Settler(DealStore store, Ledger ledger, Spot spot, Clock clock) {
        this.store = store;
        this.ledger = ledger;
        this.spot = spot;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${options.settle-every-ms}", initialDelayString = "${options.settle-every-ms}")
    void settle() {
        Instant now = clock.instant();
        for (String name : store.expiredUnpaid(now)) {
            if (store.anyPending(name)) {
                continue; // the Sweeper finishes those first
            }
            Contract c = Contract.parse(name);
            Settlement fixing = store.settlement(name).orElse(null);
            if (fixing == null) {
                OptionalLong price = spot.last(c.underlying());
                if (price.isEmpty()) continue;
                fixing = store.fix(name, price.getAsLong(), c.payout(price.getAsLong()), now);
            }
            try {
                int holders = ledger.redeem(name, fixing.payoutPaise());
                store.paid(name, now);
                log.info("{} expired at {}: {} holders got {} paise per unit", name, fixing.spotPaise(), holders, fixing.payoutPaise());
            } catch (RestClientException e) {
                log.warn("{} can't be paid out yet: {}", name, e.getMessage());
            }
        }
    }
}
