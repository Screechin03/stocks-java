package com.stocks.order.metrics;

import java.time.Clock;

/** Counts events per second, for the last minute. */
final class PerSecond {

    static final int SECONDS = 60;

    private final Clock clock;
    private final int[] counts = new int[SECONDS + 1]; // the extra one is the second we are in, not finished yet
    private long newest;

    PerSecond(Clock clock) {
        this.clock = clock;
        this.newest = now();
    }

    private long now() {
        return clock.instant().getEpochSecond();
    }

    synchronized void count() {
        moveTo(now());
        counts[index(newest)]++;
    }

    /** The last 60 complete seconds, oldest first. */
    synchronized int[] lastMinute() {
        moveTo(now());
        int[] result = new int[SECONDS];
        for (int i = 0; i < SECONDS; i++) {
            result[i] = counts[index(newest - SECONDS + i)];
        }
        return result;
    }

    private void moveTo(long second) {
        for (long s = Math.max(newest + 1, second - SECONDS); s <= second; s++) {
            counts[index(s)] = 0;
        }
        newest = Math.max(newest, second);
    }

    private static int index(long second) {
        return (int) (second % (SECONDS + 1));
    }
}
