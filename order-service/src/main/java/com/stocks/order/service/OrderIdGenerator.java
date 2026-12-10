package com.stocks.order.service;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Unique, increasing order IDs. AtomicLong makes incrementAndGet() safe across request threads without a lock.
 *
 * Known flaw (on purpose, fixed later): it restarts at 1 when the service restarts, and two instances
 * would hand out the same IDs. Real fixes: a database sequence, or Snowflake-style IDs (time + node + counter).
 */
@Component
public class OrderIdGenerator {

    private final AtomicLong last = new AtomicLong();

    public long next() {
        return last.incrementAndGet();
    }
}
