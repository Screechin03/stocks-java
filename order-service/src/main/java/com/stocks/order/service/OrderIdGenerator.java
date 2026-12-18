package com.stocks.order.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Unique, always increasing order IDs that are also TIMESTAMPS: microseconds since 1970.
 * ~1.8e15 fits in a JavaScript number (max safe 9e15), which matters for the React UI.
 *
 * Two orders in the same microsecond, or a clock that was set back? Then the ID is simply the previous one + 1.
 * updateAndGet makes "read the last, compute the next, store it" one atomic step, without a lock.
 *
 * Phase 8 change: the time used to be read once, at startup, and from there it only counted +1. Fine for uniqueness,
 * but the engine now forgets IDs older than a minute, and for that an ID has to tell its age (see SeenOrders).
 * It also starts after the highest ID in the database: if the machine's clock is wrong after a reboot, new orders must
 * not look older than existing ones.
 *
 * Still wrong for multiple instances: two could pick the same microsecond. Real fix: Snowflake IDs, which put a
 * machine number next to the timestamp.
 */
@Component
public class OrderIdGenerator {

    private final Clock clock;
    private final AtomicLong last;

    public OrderIdGenerator(Clock clock, OrderStore store) {
        this.clock = clock;
        this.last = new AtomicLong(store.highestId());
    }

    public long next() {
        Instant now = clock.instant();
        long micros = now.getEpochSecond() * 1_000_000 + now.getNano() / 1_000;
        return last.updateAndGet(previous -> Math.max(previous + 1, micros));
    }
}
