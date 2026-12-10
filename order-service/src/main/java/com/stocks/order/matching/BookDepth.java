package com.stocks.order.matching;

import com.stocks.engine.PriceLevel;

import java.util.List;

/** A point-in-time copy of the top of one order book. */
public record BookDepth(String symbol, List<PriceLevel> bids, List<PriceLevel> asks) {

    public BookDepth {
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
