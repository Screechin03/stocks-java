package com.stocks.options.market;

import com.stocks.options.pricing.BlackScholes;
import com.stocks.options.pricing.BlackScholes.Greeks;
import com.stocks.options.pricing.Surface;

import java.time.Duration;
import java.time.Instant;

/**
 * The exchange as the other side of every option trade: it names a price to buy at and a slightly higher one to sell
 * at, like a bank for currencies. A real options market is an order book like our shares; a dealer is much simpler,
 * always has a price, and its spread is its pay for taking the risk.
 */
public final class Dealer {

    /** India's risk-free rate, roughly what a 3-month treasury bill pays. Players can change it: see Economy. */
    public static final double RATE = Economy.Conditions.NORMAL.rate();
    static final long TICK = 5;
    private static final double YEAR_MILLIS = 365.0 * 24 * 60 * 60 * 1000;

    /**
     * Prices of one unit, in paise.
     *
     * @param mid what Black-Scholes says; you buy a little above it (ask) and sell a little below it (bid)
     * @param vol the implied volatility used
     */
    public record Quote(String contract, long bid, long ask, long mid, double vol, Greeks greeks) {
    }

    private Dealer() {
    }

    public static double years(Instant now, Instant expiry) {
        return Math.max(0, Duration.between(now, expiry).toMillis() / YEAR_MILLIS);
    }

    public static Quote quote(Contract c, long spotPaise, Instant now) {
        return quote(c, spotPaise, now, Economy.Conditions.NORMAL);
    }

    public static Quote quote(Contract c, long spotPaise, Instant now, Economy.Conditions economy) {
        double years = years(now, c.expiry());
        double vol = Surface.vol(spotPaise, c.strikePaise(), years, economy.fear());
        double mid = BlackScholes.price(c.kind(), spotPaise, c.strikePaise(), years, economy.rate(), vol);
        double half = Math.max(TICK, mid * 0.01); // 1% each way, at least one tick
        long bid = Math.max(0, (long) Math.floor((mid - half) / TICK) * TICK);
        long ask = Math.max(TICK, (long) Math.ceil((mid + half) / TICK) * TICK);
        Greeks greeks = BlackScholes.greeks(c.kind(), spotPaise, c.strikePaise(), years, economy.rate(), vol);
        return new Quote(c.name(), bid, ask, Math.round(mid), vol, greeks);
    }
}
