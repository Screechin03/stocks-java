package com.stocks.simulator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The quotes a market maker wants around a fair price, and how to get from the quotes it has to those.
 *
 * The bot keeps NO memory of its orders. Each tick it compares DESIRED with ACTUAL (read from the order service) and
 * fixes the difference, like a Kubernetes controller. If it crashes or a request gets lost, the next tick repairs it.
 */
final class Ladder {

    static final int LEVELS = 8;

    record Quote(String side, long price, long quantity) {
    }

    /** @param pending accepted, but the engine hasn't processed it yet */
    record Resting(long id, String side, long price, long remaining, boolean pending) {
    }

    record Plan(List<Long> cancel, List<Quote> place) {
    }

    private Ladder() {
    }

    /** Prices sit on a fixed grid, {@code apart} (0.001 = 0.1%) from each other: a small move leaves most quotes valid. */
    static long gridStep(long price, long tickSize, double apart) {
        return Math.max(1, Math.round(price * apart / tickSize)) * tickSize;
    }

    static List<Quote> around(long fair, long step, long lower, long upper) {
        long bestBid = Math.floorDiv(fair, step) * step;
        long bestAsk = bestBid + step;
        List<Quote> quotes = new ArrayList<>();
        for (int i = 0; i < LEVELS; i++) {
            long bid = bestBid - i * step;
            long ask = bestAsk + i * step;
            if (bid >= lower) quotes.add(new Quote("BUY", bid, size(bid / step, i)));
            if (ask <= upper) quotes.add(new Quote("SELL", ask, size(ask / step, i)));
        }
        return quotes;
    }

    /** More shares further from the price, and a bit uneven per price so the book has a shape. */
    private static long size(long gridIndex, int level) {
        return 30 + 18L * level + Math.floorMod(gridIndex * 7919, 60);
    }

    static Plan plan(List<Quote> desired, List<Resting> actual) {
        Map<String, Quote> missing = new HashMap<>();
        desired.forEach(q -> missing.put(q.side() + q.price(), q));
        List<Long> cancel = new ArrayList<>();
        for (Resting order : actual) {
            Quote wanted = missing.get(order.side() + order.price());
            if (wanted != null && order.remaining() >= 25) {
                missing.remove(order.side() + order.price());
            } else {
                cancel.add(order.id()); // wrong price, nearly used up, or a duplicate
            }
        }
        return new Plan(cancel, desired.stream().filter(q -> missing.containsKey(q.side() + q.price())).toList());
    }
}
