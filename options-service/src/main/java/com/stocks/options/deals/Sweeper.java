package com.stocks.options.deals;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/** Finishes deals that got no answer from the ledger: asks again, with the same reference. */
@Component
class Sweeper {

    private static final Logger log = LoggerFactory.getLogger(Sweeper.class);
    /** Leave the request that is still working on it alone for a moment. */
    private static final Duration GRACE = Duration.ofSeconds(3);

    private final DealStore store;
    private final Desk desk;
    private final Clock clock;

    Sweeper(DealStore store, Desk desk, Clock clock) {
        this.store = store;
        this.desk = desk;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${options.sweep-every-ms}", initialDelayString = "${options.sweep-every-ms}")
    void sweep() {
        for (Deal d : store.pendingSince(clock.instant().minus(GRACE))) {
            Deal after = desk.finish(d);
            log.info("deal {} was {}, now {}", d.id(), d.status(), after.status());
        }
    }
}
