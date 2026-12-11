package com.stocks.order.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Unique, increasing order IDs. AtomicLong makes incrementAndGet() safe across request threads without a lock.
 *
 * Phase 3 change: IDs used to restart at 1, which was harmless when the engine lived and died with this service.
 * Now the engine outlives us (it rebuilds its books from Kafka), so a restarted order service handing out ID 1
 * again would collide with an order still resting in the book. Seeding with (milliseconds since 1970 × 1000)
 * keeps IDs increasing across restarts, as long as we stay under 1000 orders per millisecond on average.
 * ~1.8e15 also fits in a JavaScript number (max safe 9e15), which matters for the React UI.
 *
 * Still wrong for multiple instances (two would hand out overlapping ranges). Real fixes: database sequence,
 * or Snowflake IDs (timestamp + machine ID + counter).
 */
@Component
public class OrderIdGenerator {

    private final AtomicLong last;

    public OrderIdGenerator(Clock clock) {
        this.last = new AtomicLong(clock.millis() * 1_000);
    }

    public long next() {
        return last.incrementAndGet();
    }
}
