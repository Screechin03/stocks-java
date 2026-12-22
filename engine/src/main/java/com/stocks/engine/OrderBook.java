package com.stocks.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;

/**
 * The limit order book for one symbol, matched with price-time priority.
 *
 * NOT thread-safe, on purpose: exactly one thread owns a book and processes its orders one at a time.
 * That makes it lock-free and deterministic (same input sequence → same trades, same IDs).
 */
public final class OrderBook {

    private final String symbol;

    /** Buy side: highest price first. Each price level is a FIFO queue (earliest order at the head). */
    private final TreeMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    /** Sell side: lowest price first. */
    private final TreeMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();
    /** Every resting order by ID, for O(1) lookup on cancel. */
    private final Map<Long, Order> ordersById = new HashMap<>();

    private long tradeSequence = 0;

    public OrderBook(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        this.symbol = symbol;
    }

    /** Rebuilds a book from a snapshot. Nothing is matched: these orders were already resting side by side. */
    public static OrderBook restore(BookState state) {
        OrderBook book = new OrderBook(state.symbol());
        book.tradeSequence = state.tradeSequence();
        state.bids().forEach(o -> book.restore(o, Side.BUY));
        state.asks().forEach(o -> book.restore(o, Side.SELL));
        return book;
    }

    private void restore(BookState.RestingOrder o, Side side) {
        rest(Order.restored(o.id(), symbol, side, o.price(), o.quantity(), o.remaining()));
    }

    /** The whole book as plain data, for a snapshot. */
    public BookState state() {
        return new BookState(symbol, tradeSequence, inPriorityOrder(bids), inPriorityOrder(asks));
    }

    private static List<BookState.RestingOrder> inPriorityOrder(TreeMap<Long, ArrayDeque<Order>> sideBook) {
        return sideBook.values().stream().flatMap(ArrayDeque::stream)
                .map(o -> new BookState.RestingOrder(o.id(), o.price(), o.quantity(), o.remaining()))
                .toList();
    }

    /** Matches the incoming order against the opposite side, then rests or expires any remainder. */
    public MatchResult submit(Order incoming) {
        if (!incoming.symbol().equals(symbol)) {
            return MatchResult.rejected(incoming.id(), "wrong symbol " + incoming.symbol() + " for book " + symbol);
        }
        if (ordersById.containsKey(incoming.id())) {
            return MatchResult.rejected(incoming.id(), "duplicate order id " + incoming.id());
        }

        List<Trade> trades = new ArrayList<>();
        TreeMap<Long, ArrayDeque<Order>> opposite = incoming.side() == Side.BUY ? asks : bids;

        // Walk price levels from best to worst while the incoming order still has quantity and the price is acceptable.
        while (incoming.remaining() > 0 && !opposite.isEmpty()) {
            Map.Entry<Long, ArrayDeque<Order>> bestLevel = opposite.firstEntry();
            long levelPrice = bestLevel.getKey();
            if (!isPriceAcceptable(incoming, levelPrice)) {
                break; // limit reached: everything deeper in the book is even worse
            }

            ArrayDeque<Order> queue = bestLevel.getValue();
            // Within a level, fill the oldest order first (time priority).
            while (incoming.remaining() > 0 && !queue.isEmpty()) {
                Order resting = queue.peekFirst();
                long qty = Math.min(incoming.remaining(), resting.remaining());

                incoming.fill(qty);
                resting.fill(qty);
                trades.add(newTrade(incoming, resting, levelPrice, qty));

                if (resting.isFilled()) {
                    queue.pollFirst();
                    ordersById.remove(resting.id());
                }
            }
            if (queue.isEmpty()) {
                opposite.remove(levelPrice); // never leave empty levels behind, or firstEntry() would lie
            }
        }

        long filled = incoming.filled();
        if (incoming.isFilled()) {
            return new MatchResult(incoming.id(), MatchResult.Outcome.FILLED, trades, filled, 0, 0, null);
        }
        if (incoming.type() == OrderType.LIMIT) {
            rest(incoming);
            return new MatchResult(incoming.id(), MatchResult.Outcome.RESTING, trades, filled, incoming.remaining(), 0, null);
        }
        // Market order ran out of liquidity: it never rests, the remainder expires.
        return new MatchResult(incoming.id(), MatchResult.Outcome.EXPIRED, trades, filled, 0, incoming.remaining(), null);
    }

    /** Removes a resting order. Returns the unfilled quantity removed so the ledger can release exactly that much. */
    public CancelResult cancel(long orderId) {
        Order order = ordersById.remove(orderId);
        if (order == null) {
            return CancelResult.notFound(orderId); // unknown, already filled, or already cancelled
        }
        TreeMap<Long, ArrayDeque<Order>> sideBook = order.side() == Side.BUY ? bids : asks;
        ArrayDeque<Order> queue = sideBook.get(order.price());
        queue.remove(order); // O(n) within one price level; see note in the Phase 1 walkthrough
        if (queue.isEmpty()) {
            sideBook.remove(order.price());
        }
        return new CancelResult(orderId, true, order.remaining());
    }

    private boolean isPriceAcceptable(Order incoming, long levelPrice) {
        if (incoming.type() == OrderType.MARKET) {
            return true;
        }
        return incoming.side() == Side.BUY
                ? levelPrice <= incoming.price()   // buyer won't pay more than their limit
                : levelPrice >= incoming.price();  // seller won't accept less than their limit
    }

    private void rest(Order order) {
        TreeMap<Long, ArrayDeque<Order>> sideBook = order.side() == Side.BUY ? bids : asks;
        sideBook.computeIfAbsent(order.price(), p -> new ArrayDeque<>()).addLast(order);
        ordersById.put(order.id(), order);
    }

    private Trade newTrade(Order incoming, Order resting, long price, long qty) {
        long seq = ++tradeSequence;
        Order buy = incoming.side() == Side.BUY ? incoming : resting;
        Order sell = incoming.side() == Side.SELL ? incoming : resting;
        return new Trade(symbol + "-" + seq, symbol, seq, price, qty, buy.id(), sell.id(), incoming.side(),
                buy.remaining(), sell.remaining());
    }

    // ---- read-only views ----

    public String symbol() { return symbol; }

    public OptionalLong bestBid() {
        return bids.isEmpty() ? OptionalLong.empty() : OptionalLong.of(bids.firstKey());
    }

    public OptionalLong bestAsk() {
        return asks.isEmpty() ? OptionalLong.empty() : OptionalLong.of(asks.firstKey());
    }

    public List<PriceLevel> bidLevels(int depth) { return levels(bids, depth); }

    public List<PriceLevel> askLevels(int depth) { return levels(asks, depth); }

    /** One resting order, if it is still in the book. */
    public Optional<Order> resting(long orderId) { return Optional.ofNullable(ordersById.get(orderId)); }

    public int restingOrderCount() { return ordersById.size(); }

    /** Order IDs at one price, in queue (time-priority) order. For tests and debugging. */
    List<Long> orderIdsAt(Side side, long price) {
        ArrayDeque<Order> queue = (side == Side.BUY ? bids : asks).get(price);
        return queue == null ? List.of() : queue.stream().map(Order::id).toList();
    }

    /** Remaining quantity of a resting order, or 0 if it is not in the book. For tests and debugging. */
    long remainingOf(long orderId) {
        Order o = ordersById.get(orderId);
        return o == null ? 0 : o.remaining();
    }

    private static List<PriceLevel> levels(TreeMap<Long, ArrayDeque<Order>> sideBook, int depth) {
        List<PriceLevel> out = new ArrayList<>();
        for (Map.Entry<Long, ArrayDeque<Order>> e : sideBook.entrySet()) {
            if (out.size() == depth) break;
            long qty = 0;
            for (Order o : e.getValue()) qty += o.remaining();
            out.add(new PriceLevel(e.getKey(), qty, e.getValue().size()));
        }
        return out;
    }
}
