package com.stocks.engine;

/** Aggregated view of one price in the book, as shown on a market depth screen. */
public record PriceLevel(long price, long quantity, int orderCount) {
}
