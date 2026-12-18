package com.stocks.marketdata;

/**
 * Open, high, low, close and volume of one time bucket. Prices in paise.
 *
 * @param time start of the bucket, in seconds since 1970
 */
public record Candle(long time, long open, long high, long low, long close, long volume) {

    static Candle first(long time, long price, long quantity) {
        return new Candle(time, price, price, price, price, quantity);
    }

    Candle withTrade(long price, long quantity) {
        return new Candle(time, open, Math.max(high, price), Math.min(low, price), price, volume + quantity);
    }

    /** Merges a LATER candle into this one: how 5-second candles become 1-minute candles. */
    Candle merge(Candle next) {
        return new Candle(time, open, Math.max(high, next.high), Math.min(low, next.low), next.close,
                volume + next.volume);
    }
}
