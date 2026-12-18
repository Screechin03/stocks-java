package com.stocks.engine;

import java.util.List;

/**
 * Everything needed to rebuild one {@link OrderBook} exactly: the resting orders and the trade counter.
 *
 * Both lists are in PRIORITY order (best price first, oldest first within a price). The order of the list is how we
 * store time priority, because orders carry no timestamp.
 */
public record BookState(String symbol, long tradeSequence, List<RestingOrder> bids, List<RestingOrder> asks) {

    public BookState {
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }

    /** @param quantity the original size; remaining is what is still open */
    public record RestingOrder(long id, long price, long quantity, long remaining) {
    }
}
