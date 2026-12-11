package com.stocks.order.service;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.order.domain.OrderStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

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

    public void apply(EngineEvent event) {
        Instant now = clock.instant();
        switch (event) {
            case TradeExecuted t -> {
                store.update(t.buyOrderId(), o -> o.applyTrade(t.buyRemaining(), t.sequence(), now));
                store.update(t.sellOrderId(), o -> o.applyTrade(t.sellRemaining(), t.sequence(), now));
            }
            case OrderUpdated u -> store.update(u.orderId(), o -> o.applyUpdate(
                    OrderStatus.valueOf(u.state().name()), u.remainingQuantity(), u.releasedQuantity(),
                    u.reason(), u.sequence(), now));
        }
    }
}
