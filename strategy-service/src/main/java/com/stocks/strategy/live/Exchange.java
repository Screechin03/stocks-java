package com.stocks.strategy.live;

import com.stocks.engine.Side;
import com.stocks.strategy.Bar;

import java.util.List;
import java.util.Optional;

/** What the live runner needs from the other services. An interface, so that the runner can be tested without them. */
public interface Exchange {

    /** @param source the real index or share it follows, or null */
    record Listed(String symbol, String source) {
    }

    Optional<Listed> find(String symbol);

    /** Finished bars only, oldest first. The one that is still growing would make a rule change its mind every second. */
    List<Bar> closedBars(String symbol, int seconds, int limit);

    /**
     * Buys or sells right away, in the name of the trader.
     *
     * @param requestId the IDEMPOTENCY KEY. Asking again with the same one returns the order from the first time.
     * @return the order's ID
     * @throws Refused when the answer is a clear no. Anything else that goes wrong means "ask again later".
     */
    long order(String requestId, String trader, String symbol, Side side, long quantity);

    /** @return empty while the order can still trade, or while the ledger hasn't booked all of it yet */
    Optional<Filled> outcome(String trader, long orderId);

    record Filled(long quantity, long valuePaise) {
    }

    class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }
}
