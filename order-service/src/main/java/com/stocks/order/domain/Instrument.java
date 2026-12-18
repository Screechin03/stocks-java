package com.stocks.order.domain;

/**
 * Something that can be traded.
 *
 * @param name   a readable name, null for the house stocks
 * @param source the real index or share it follows (e.g. "^NSEI"), null if its price is made here
 * @param lower  daily price band in paise, see ExchangeProperties.PriceBand
 */
public record Instrument(String symbol, String name, String source, long lower, long upper) {
}
