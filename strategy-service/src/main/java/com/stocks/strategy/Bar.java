package com.stocks.strategy;

/**
 * The prices of one stretch of time, in paise.
 *
 * @param time start of the stretch, in seconds since 1970
 */
public record Bar(long time, long open, long high, long low, long close) {
}
