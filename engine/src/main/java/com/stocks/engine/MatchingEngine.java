package com.stocks.engine;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Routes orders to one {@link OrderBook} per symbol.
 *
 * NOT thread-safe by design. In Phase 3 each engine thread owns a set of symbols (via Kafka partitions keyed
 * by symbol), so a given book is only ever touched by one thread.
 */
public final class MatchingEngine {

    private final Map<String, OrderBook> books = new HashMap<>();

    public MatchResult submit(Order order) {
        return books.computeIfAbsent(order.symbol(), OrderBook::new).submit(order);
    }

    public CancelResult cancel(String symbol, long orderId) {
        OrderBook book = books.get(symbol);
        return book == null ? CancelResult.notFound(orderId) : book.cancel(orderId);
    }

    public Optional<OrderBook> book(String symbol) {
        return Optional.ofNullable(books.get(symbol));
    }
}
