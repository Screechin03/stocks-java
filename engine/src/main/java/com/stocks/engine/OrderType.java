package com.stocks.engine;

public enum OrderType {
    /** Trade only at the given price or better; any unfilled remainder rests in the book. */
    LIMIT,
    /** Trade immediately at the best available prices; any unfilled remainder expires (never rests). */
    MARKET
}
