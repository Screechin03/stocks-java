package com.stocks.strategy;

/**
 * The average of the last n prices. A RING BUFFER: the newest price overwrites the oldest one, and the sum is kept up
 * to date, so adding a price costs the same for n = 2 and n = 200. A sum of longs never gets inexact, one of doubles does.
 */
final class Average {

    private final long[] last;
    private long sum;
    private int count;

    Average(int n) {
        last = new long[n];
    }

    void add(long price) {
        int i = count % last.length;
        sum += price - last[i]; // still 0 in the first round
        last[i] = price;
        count++;
    }

    boolean isFull() {
        return count >= last.length;
    }

    double value() {
        return (double) sum / last.length;
    }
}
