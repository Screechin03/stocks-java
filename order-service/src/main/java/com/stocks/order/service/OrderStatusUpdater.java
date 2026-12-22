package com.stocks.order.service;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.OrderStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Applies engine events to orders. Idempotent: applying the same event twice, or an older one after a newer one,
 * changes nothing (see OrderRecord.lastSequence). Events about orders we don't know are ignored.
 *
 * A trade updates BOTH sides. That's how a resting (maker) order learns it was filled: the engine never sends
 * a separate update for it, the trade carries each side's remaining quantity.
 */
@Component
public class OrderStatusUpdater {

    private final OrderStore store;
    private final Clock clock;

    public OrderStatusUpdater(OrderStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Applies many events at once: one order may be in several of them, and is still loaded and saved only once. */
    public void apply(List<EngineEvent> events) {
        Instant now = clock.instant();
        Map<Long, UnaryOperator<OrderRecord>> changes = new HashMap<>();
        for (EngineEvent event : events) {
            switch (event) {
                case TradeExecuted t -> {
                    add(changes, t.buyOrderId(), o -> o.applyTrade(t.buyRemaining(), t.sequence(), now));
                    add(changes, t.sellOrderId(), o -> o.applyTrade(t.sellRemaining(), t.sequence(), now));
                }
                case OrderUpdated u -> add(changes, u.orderId(), o -> o.applyUpdate(
                        OrderStatus.valueOf(u.state().name()), u.remainingQuantity(), u.releasedQuantity(),
                        u.reason(), u.sequence(), now));
            }
        }
        store.update(changes);
    }

    /** Chains the changes of one order, oldest first. */
    private static void add(Map<Long, UnaryOperator<OrderRecord>> changes, long orderId, UnaryOperator<OrderRecord> change) {
        changes.merge(orderId, change, (first, next) -> o -> next.apply(first.apply(o)));
    }
}
