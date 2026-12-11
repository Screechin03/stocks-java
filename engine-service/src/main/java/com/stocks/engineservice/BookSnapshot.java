package com.stocks.engineservice;

import com.stocks.engine.PriceLevel;

import java.util.List;

/**
 * An immutable copy of the top of one book (prices in paise).
 * Immutable is the key word: the consumer thread builds it, other threads only ever read it.
 *
 * @param sequence last event sequence included, so a reader can tell which of two snapshots is newer
 */
public record BookSnapshot(String symbol, long sequence, List<PriceLevel> bids, List<PriceLevel> asks) {

    public BookSnapshot {
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
