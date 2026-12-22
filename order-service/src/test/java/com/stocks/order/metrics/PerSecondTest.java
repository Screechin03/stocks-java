package com.stocks.order.metrics;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PerSecondTest {

    private Instant now = Instant.parse("2026-12-19T10:00:00Z");
    private final PerSecond counter = new PerSecond(new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

    private void count(int times) {
        for (int i = 0; i < times; i++) counter.count();
    }

    @Test
    void countsWholeSecondsOldestFirst() {
        count(3);
        now = now.plusSeconds(1);
        count(5);
        now = now.plusSeconds(1);
        count(9); // this second isn't over yet, so it isn't reported

        int[] minute = counter.lastMinute();

        assertEquals(PerSecond.SECONDS, minute.length);
        assertEquals(3, minute[58]);
        assertEquals(5, minute[59]);
        assertEquals(8, Arrays.stream(minute).sum());
    }

    @Test
    void quietSecondsAreZeroAlsoAfterALongPause() {
        count(7);
        now = now.plus(Duration.ofMinutes(10));
        assertEquals(0, Arrays.stream(counter.lastMinute()).sum());
    }
}
