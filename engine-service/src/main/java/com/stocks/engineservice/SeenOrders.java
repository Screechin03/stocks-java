package com.stocks.engineservice;

import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/**
 * Recognises a NewOrder that was delivered twice, WITHOUT remembering every order ever placed.
 *
 * Until Phase 8 this was a set of all IDs. It grew forever, so a snapshot would have grown forever too. Now it keeps
 * the IDs of the last minute and calls anything older a duplicate. Why is that allowed?
 *  - IDs are time (microseconds since 1970, see OrderIdGenerator), so the ID itself tells its age.
 *  - A NEW order can't be a minute late: order-service refuses to save an order whose hold is more than ~12 s old
 *    (HoldSweeper), and its outbox sends in order.
 *  - "The last minute" is measured against the newest ID in the log, never against the clock. Kafka may be down for
 *    a day and nothing changes. It also keeps the engine deterministic: a replay tomorrow decides the same.
 */
final class SeenOrders {

    static final long WINDOW = 60_000_000L; // one minute, in IDs (microseconds)

    enum Verdict { NEW, DUPLICATE, TOO_OLD }

    private final TreeSet<Long> recent = new TreeSet<>();
    private long newest;

    SeenOrders() {
    }

    SeenOrders(Collection<Long> recent, long newest) {
        this.recent.addAll(recent);
        this.newest = newest;
    }

    Verdict check(long orderId) {
        if (orderId < newest - WINDOW) {
            return Verdict.TOO_OLD;
        }
        if (!recent.add(orderId)) {
            return Verdict.DUPLICATE;
        }
        if (orderId > newest) {
            newest = orderId;
            recent.headSet(newest - WINDOW).clear(); // forget what can only be TOO_OLD from now on
        }
        return Verdict.NEW;
    }

    List<Long> recent() {
        return List.copyOf(recent);
    }

    long newest() {
        return newest;
    }
}
