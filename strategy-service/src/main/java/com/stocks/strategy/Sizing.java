package com.stocks.strategy;

/** How many shares to buy. The backtest and the live runner must use the same answer, or one says nothing about the other. */
public final class Sizing {

    private Sizing() {
    }

    /** As many as the money is enough for. 1% stays free, because the price moves until the order is filled. */
    public static long affordable(long cash, long price) {
        return (long) (cash * 0.99 / price);
    }
}
