package com.stocks.order.metrics;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RecentTimesTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long MILLI = 1_000_000L;

    private final AtomicLong now = new AtomicLong(1_000 * SECOND);
    private final RecentTimes times = new RecentTimes(now::get);

    @Test
    void p99ShowsTheSlowOnesThatTheMedianHides() {
        for (int i = 0; i < 98; i++) times.record(5 * MILLI);
        for (int i = 0; i < 2; i++) times.record(900 * MILLI);

        RecentTimes.Summary s = times.summary(60);

        assertEquals(100, s.count());
        assertEquals(5_000, s.p50(), 50);      // microseconds, correct to 2 digits
        assertEquals(900_000, s.p99(), 9_000);
    }

    @Test
    void forgetsWhatIsOlderThanAMinute() {
        times.record(900 * MILLI);
        now.addAndGet(60 * SECOND);
        times.record(5 * MILLI);

        assertEquals(1, times.summary(60).count());
        assertEquals(5_000, times.summary(60).p99(), 50);
    }

    @Test
    void canLookBackLessFar() {
        times.record(900 * MILLI);
        now.addAndGet(20 * SECOND);
        times.record(5 * MILLI);

        assertEquals(1, times.summary(10).count());
        assertEquals(2, times.summary(30).count());
    }

    @Test
    void nothingMeasuredIsZeroAndAClockGoingBackwardsIsNotAnError() {
        assertEquals(new RecentTimes.Summary(0, 0, 0), times.summary(60));
        times.record(-5);
        assertEquals(0, times.summary(60).p50());
    }
}
