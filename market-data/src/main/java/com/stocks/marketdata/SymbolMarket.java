package com.stocks.marketdata;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Everything we know about one symbol. Written by the Kafka thread, read by HTTP and broadcast threads, so every
 * method is synchronized and hands out copies.
 */
final class SymbolMarket {

    static final int BASE_SECONDS = 5;
    private static final long IST_MILLIS = 19_800_000; // the trading day starts at midnight in India, not in UTC
    private static final long DAY_MILLIS = 86_400_000;
    private static final int MAX_CANDLES = 5_000;   // ~7 hours of 5-second candles
    private static final int MAX_UNSENT_TRADES = 20;

    record Level(long price, long quantity) {
    }

    record Print(long price, long quantity, String aggressor) {
    }

    /** One symbol's part of a frame. trades = what happened since the previous frame. */
    record Quote(String symbol, DayStats day, long last, Candle candle, List<Level> bids, List<Level> asks,
                 List<Print> trades) {
    }

    private final String symbol;
    private final ArrayDeque<Candle> candles = new ArrayDeque<>();
    private final Deque<Print> unsent = new ArrayDeque<>();
    private List<Level> bids = List.of();
    private List<Level> asks = List.of();
    private DayStats day;
    private long lastSequence;
    private boolean changed;

    SymbolMarket(String symbol) {
        this.symbol = symbol;
    }

    synchronized void onTrade(long sequence, long epochMillis, long price, long quantity, String aggressor) {
        if (sequence <= lastSequence) {
            return; // redelivered
        }
        lastSequence = sequence;
        long today = (epochMillis + IST_MILLIS) / DAY_MILLIS;
        if (day == null || today > day.day()) {
            day = DayStats.first(today, candles.isEmpty() ? 0 : candles.getLast().close(), price);
        }
        day = day.withTrade(price, quantity, aggressor.equals("BUY"));
        long bucket = epochMillis / 1000 / BASE_SECONDS * BASE_SECONDS;
        Candle current = candles.peekLast();
        if (current != null && bucket <= current.time()) {
            candles.removeLast();
            candles.addLast(current.withTrade(price, quantity));
        } else {
            candles.addLast(Candle.first(bucket, price, quantity));
            if (candles.size() > MAX_CANDLES) candles.removeFirst();
        }
        unsent.addLast(new Print(price, quantity, aggressor));
        if (unsent.size() > MAX_UNSENT_TRADES) unsent.removeFirst();
        changed = true;
    }

    synchronized void onBook(List<Level> newBids, List<Level> newAsks) {
        if (newBids.equals(bids) && newAsks.equals(asks)) {
            return;
        }
        bids = List.copyOf(newBids);
        asks = List.copyOf(newAsks);
        changed = true;
    }

    /** The newest {@code limit} candles of {@code seconds} each, oldest first. */
    synchronized List<Candle> candles(int seconds, int limit) {
        List<Candle> merged = new ArrayList<>();
        for (Candle c : candles) {
            long bucket = c.time() / seconds * seconds;
            if (!merged.isEmpty() && merged.getLast().time() == bucket) {
                merged.set(merged.size() - 1, merged.getLast().merge(c));
            } else {
                merged.add(new Candle(bucket, c.open(), c.high(), c.low(), c.close(), c.volume()));
            }
        }
        return List.copyOf(merged.subList(Math.max(0, merged.size() - limit), merged.size()));
    }

    /** What changed since the last call, or null if nothing did. */
    synchronized Quote takeChanges() {
        if (!changed) {
            return null;
        }
        changed = false;
        Quote quote = quote(List.copyOf(unsent));
        unsent.clear();
        return quote;
    }

    /** The full current state, for a client that just connected. */
    synchronized Quote snapshot() {
        return quote(List.of());
    }

    private Quote quote(List<Print> trades) {
        Candle latest = candles.peekLast();
        return new Quote(symbol, day, latest == null ? 0 : latest.close(),
                latest, bids, asks, trades);
    }
}
