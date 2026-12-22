package com.stocks.simulator;

import java.util.random.RandomGenerator;

/**
 * What the market maker believes one share is worth. Three forces:
 *  - the TARGET, which players move by dragging the chart. We glide towards it, so the move is made of many real
 *    trades and not one jump.
 *  - a little mean-reverting NOISE, so the market breathes.
 *  - INVENTORY: after selling a lot, the maker asks more; after buying a lot, it bids less. That is how real market
 *    makers protect themselves, and it means that big orders from players really do move the price.
 */
final class FairPrice {

    private static final double MAX_STEP = 0.0035;             // at most 0.35% per tick towards the target
    private static final double SHARES_PER_PERCENT = 5_000;

    private final double noiseSize;
    private final double maxSkew;
    private final boolean follows;
    private long lower;
    private long upper;
    private double anchor;
    private double noise;
    private double skew;
    private long target;
    private Dials dials = Dials.NORMAL;

    FairPrice(long start, long lower, long upper) {
        this(start, lower, upper, false);
    }

    /**
     * @param follows true = the target comes from a real market. Then there is hardly any noise of our own, and big
     *                orders hardly move the price: in reality others would immediately trade it back to the index.
     */
    FairPrice(long start, long lower, long upper, boolean follows) {
        this.follows = follows;
        this.noiseSize = follows ? 0.00002 : 0.0005;
        this.maxSkew = follows ? 0.0005 : 0.03;
        this.lower = lower;
        this.upper = upper;
        this.target = clamp(start);
        this.anchor = target;
    }

    boolean follows() {
        return follows;
    }

    synchronized void setBand(long newLower, long newUpper) {
        lower = newLower;
        upper = newUpper;
    }

    synchronized long setTarget(long price) {
        target = clamp(price);
        return target;
    }

    synchronized Dials dials() {
        return dials;
    }

    synchronized void setDials(Dials dials) {
        this.dials = dials;
    }

    /** A trend: the target moves by this fraction, a little every tick. */
    synchronized void drift(double fraction) {
        target = clamp(Math.round(target * (1 + fraction)));
    }

    /**
     * News: the price jumps at once instead of gliding there. Orders resting between the old and the new price are
     * swept up by the first trades, the way a real market gaps after a surprise.
     */
    synchronized long jump(double fraction) {
        target = clamp(Math.round(target * (1 + fraction)));
        anchor = target;
        noise = 0;
        return target;
    }

    synchronized long target() {
        return target;
    }

    /** -1, 0 or +1: which way is the price being pushed right now? */
    synchronized int direction() {
        double distance = (target - anchor) / anchor;
        return Math.abs(distance) < 0.001 ? 0 : distance > 0 ? 1 : -1;
    }

    /** @param inventoryChange shares the maker holds compared to when it started */
    synchronized long next(long inventoryChange, RandomGenerator random) {
        double maxMove = anchor * MAX_STEP;
        anchor += Math.max(-maxMove, Math.min(maxMove, target - anchor));
        noise = 0.97 * noise + noiseSize * dials.volatility() * random.nextGaussian();
        skew = Math.max(-maxSkew, Math.min(maxSkew, -inventoryChange / SHARES_PER_PERCENT / 100));
        return clamp(Math.round(anchor * (1 + noise + skew)));
    }

    /** Stay 1% inside the price band, so that there is room for quotes on both sides. */
    private long clamp(long price) {
        return Math.max(Math.round(lower * 1.01), Math.min(Math.round(upper * 0.99), price));
    }
}
