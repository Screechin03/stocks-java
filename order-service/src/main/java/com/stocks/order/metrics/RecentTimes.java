package com.stocks.order.metrics;

import org.HdrHistogram.Histogram;

import java.util.function.LongSupplier;

/**
 * How long something took during the last minute: the median and the slow end.
 *
 * Why not the average? If 98 orders take 5 ms and 2 take 900 ms, the average says 23 ms, which happened to nobody.
 * p50 = 5 ms tells what is normal. p99 = 900 ms tells what the unlucky ones get, and with a hundred orders a day
 * everybody is unlucky once.
 *
 * Why a histogram? Exact percentiles need every value, sorted. A histogram only counts how many fell into each bucket:
 * fixed memory, however many there are, and correct to 2 digits. And histograms can be ADDED UP, percentiles can't
 * (the p99 of two servers is not the average of their p99s).
 */
final class RecentTimes {

    private static final int SLOTS = 6;
    private static final long SLOT_NANOS = 10_000_000_000L;

    /** Microseconds. */
    record Summary(long count, long p50, long p99) {
    }

    private final LongSupplier nanoClock;
    private final Histogram[] slots = new Histogram[SLOTS];
    private final long[] slotNumber = new long[SLOTS];

    RecentTimes(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
        for (int i = 0; i < SLOTS; i++) {
            slots[i] = new Histogram(2);
            slotNumber[i] = Long.MIN_VALUE;
        }
    }

    synchronized void record(long nanos) {
        long number = Math.floorDiv(nanoClock.getAsLong(), SLOT_NANOS);
        int i = (int) Math.floorMod(number, (long) SLOTS);
        if (slotNumber[i] != number) { // this slot still has the values of a minute ago
            slots[i].reset();
            slotNumber[i] = number;
        }
        slots[i].recordValue(Math.max(0, nanos / 1_000));
    }

    /** @param seconds 10 to 60, in steps of 10 */
    synchronized Summary summary(int seconds) {
        long oldest = Math.floorDiv(nanoClock.getAsLong(), SLOT_NANOS) - seconds / 10 + 1;
        Histogram all = new Histogram(2);
        for (int i = 0; i < SLOTS; i++) {
            if (slotNumber[i] >= oldest) all.add(slots[i]);
        }
        return new Summary(all.getTotalCount(), all.getValueAtPercentile(50), all.getValueAtPercentile(99));
    }
}
