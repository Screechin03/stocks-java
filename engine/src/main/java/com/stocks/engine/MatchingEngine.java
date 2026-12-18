package com.stocks.engine;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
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

    public List<BookState> state() {
        return books.values().stream().map(OrderBook::state)
                .sorted(Comparator.comparing(BookState::symbol)) // HashMap order is arbitrary; equal engines → equal states
                .toList();
    }

    public static MatchingEngine restore(List<BookState> states) {
        MatchingEngine engine = new MatchingEngine();
        states.forEach(s -> engine.books.put(s.symbol(), OrderBook.restore(s)));
        return engine;
    }

    public Optional<OrderBook> book(String symbol) {
        return Optional.ofNullable(books.get(symbol));
    }
}
