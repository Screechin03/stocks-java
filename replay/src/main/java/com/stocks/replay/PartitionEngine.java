package com.stocks.replay;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.engine.CancelResult;
import com.stocks.engine.MatchResult;
import com.stocks.engine.MatchingEngine;
import com.stocks.engine.Order;
import com.stocks.engine.OrderType;
import com.stocks.engine.PriceLevel;
import com.stocks.engine.Side;
import com.stocks.engine.Trade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * All the engine state for ONE Kafka partition, plus the translation between wire messages and the engine.
 *
 * Plain Java, no Spring, no Kafka: give it commands, get events back. That keeps the logic unit-testable and
 * deterministic. The same commands in the same order always produce the same events with the same sequence
 * numbers, which is what makes rebuilding by replay correct.
 *
 * Not thread-safe: exactly one Kafka consumer thread owns a partition, so exactly one thread uses this object.
 */
public final class PartitionEngine {

    private static final Logger log = LoggerFactory.getLogger(PartitionEngine.class);

    private final MatchingEngine engine;
    private final Map<String, Long> lastSequence;
    /**
     * Phase 4's outbox delivers at-least-once, so the same NewOrder can arrive twice. Processing it again after the
     * first one FILLED would trade it a second time, with no funds held for it. So: seen before → ignore.
     */
    private final SeenOrders seen;

    public PartitionEngine() {
        this.engine = new MatchingEngine();
        this.lastSequence = new HashMap<>();
        this.seen = new SeenOrders();
    }

    /** Continues from a snapshot. */
    public PartitionEngine(EngineState state) {
        this.engine = MatchingEngine.restore(state.books());
        this.lastSequence = new HashMap<>(state.sequences());
        this.seen = new SeenOrders(state.recentOrderIds(), state.newestOrderId());
    }

    /** @param nextOffset the offset of the first command this engine has not handled yet */
    public EngineState state(long nextOffset) {
        return new EngineState(EngineState.FORMAT, nextOffset, new TreeMap<>(lastSequence), seen.newest(),
                seen.recent(), engine.state());
    }

    public List<EngineEvent> handle(OrderCommand command) {
        return switch (command) {
            case NewOrder n -> onNewOrder(n);
            case CancelOrder c -> onCancel(c);
        };
    }

    private List<EngineEvent> onNewOrder(NewOrder n) {
        switch (seen.check(n.orderId())) {
            case NEW -> { }
            case DUPLICATE -> {
                return List.of(); // already handled
            }
            case TOO_OLD -> {
                // Should be a very late duplicate. Anything else means order IDs went backwards.
                log.warn("ignoring order {} for {}: more than a minute older than the newest one", n.orderId(), n.symbol());
                return List.of();
            }
        }
        Order order;
        try {
            order = new Order(n.orderId(), n.symbol(), toEngine(n.side()), toEngine(n.type()), n.pricePaise(), n.quantity());
        } catch (IllegalArgumentException | NullPointerException invalid) {
            // A bad command must become a REJECTED fact, never an exception: an exception here would stop the
            // whole partition, and every later order for these symbols would be stuck behind it.
            return List.of(updated(n.symbol(), n.orderId(), OrderState.REJECTED, 0, n.quantity(), invalid.getMessage()));
        }

        MatchResult result = engine.submit(order);

        List<EngineEvent> events = new ArrayList<>(result.trades().size() + 1);
        for (Trade t : result.trades()) {
            events.add(new TradeExecuted(nextId(t.symbol()), t.symbol(), lastSequence.get(t.symbol()), t.tradeId(),
                    t.price(), t.quantity(), t.buyOrderId(), t.sellOrderId(), fromEngine(t.aggressorSide()),
                    t.buyRemaining(), t.sellRemaining()));
        }
        events.add(switch (result.outcome()) {
            case FILLED -> updated(n.symbol(), n.orderId(), OrderState.FILLED, 0, 0, null);
            case RESTING -> updated(n.symbol(), n.orderId(),
                    result.filledQuantity() > 0 ? OrderState.PARTIALLY_FILLED : OrderState.OPEN,
                    result.restingQuantity(), 0, null);
            case EXPIRED -> updated(n.symbol(), n.orderId(), OrderState.EXPIRED, 0, result.expiredQuantity(),
                    "not enough liquidity for the remaining quantity");
            case REJECTED -> updated(n.symbol(), n.orderId(), OrderState.REJECTED, 0, n.quantity(), result.rejectReason());
        });
        return events;
    }

    private List<EngineEvent> onCancel(CancelOrder c) {
        CancelResult result = engine.cancel(c.symbol(), c.orderId());
        if (!result.cancelled()) {
            return List.of(); // already filled or unknown: nothing changed, so there is no fact to publish
        }
        return List.of(updated(c.symbol(), c.orderId(), OrderState.CANCELLED, 0, result.cancelledQuantity(), null));
    }

    /** Top of the book for one symbol, as of the last event. */
    public BookSnapshot snapshot(String symbol, int levels) {
        long seq = lastSequence.getOrDefault(symbol, 0L);
        return engine.book(symbol)
                .map(b -> new BookSnapshot(symbol, seq, b.bidLevels(levels), b.askLevels(levels)))
                .orElse(new BookSnapshot(symbol, seq, List.of(), List.of()));
    }

    /** What is left of these orders in the book: + to buy, - to sell. Orders that are no longer there are left out. */
    public List<PriceLevel> resting(String symbol, Collection<Long> orderIds) {
        return engine.book(symbol).stream().flatMap(b -> orderIds.stream().flatMap(id -> b.resting(id).stream()))
                .map(o -> new PriceLevel(o.price(), o.side() == Side.BUY ? o.remaining() : -o.remaining(), 1))
                .toList();
    }

    public Set<String> symbols() {
        return lastSequence.keySet();
    }

    private OrderUpdated updated(String symbol, long orderId, OrderState state, long remaining, long released, String reason) {
        String id = nextId(symbol);
        return new OrderUpdated(id, symbol, lastSequence.get(symbol), orderId, state, remaining, released, reason);
    }

    /** Advances the per-symbol sequence and returns the event ID "SYMBOL-seq". */
    private String nextId(String symbol) {
        long seq = lastSequence.merge(symbol, 1L, Long::sum);
        return symbol + "-" + seq;
    }

    private static Side toEngine(com.stocks.contracts.Side side) {
        return side == null ? null : Side.valueOf(side.name());
    }

    private static OrderType toEngine(com.stocks.contracts.OrderType type) {
        return type == null ? null : OrderType.valueOf(type.name());
    }

    private static com.stocks.contracts.Side fromEngine(Side side) {
        return com.stocks.contracts.Side.valueOf(side.name());
    }
}
