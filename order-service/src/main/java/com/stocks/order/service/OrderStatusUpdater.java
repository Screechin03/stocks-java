package com.stocks.order.service;

import com.stocks.engine.CancelResult;
import com.stocks.engine.MatchResult;
import com.stocks.engine.Trade;
import com.stocks.order.domain.OrderStatus;
import com.stocks.order.matching.EngineEventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * Turns engine output into order status changes.
 *
 * Subtle point: one incoming order can fill SEVERAL resting orders, and the MatchResult only describes
 * the incoming one. The resting (maker) orders learn about their fills only through the trades,
 * so we apply every trade to BOTH its buyer and its seller.
 */
@Component
public class OrderStatusUpdater implements EngineEventListener {

    private final OrderStore store;
    private final Clock clock;

    public OrderStatusUpdater(OrderStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Override
    public void onMatchResult(MatchResult result) {
        Instant now = clock.instant();
        for (Trade t : result.trades()) {
            store.update(t.buyOrderId(), o -> o.withFill(t.quantity(), now));
            store.update(t.sellOrderId(), o -> o.withFill(t.quantity(), now));
        }
        OrderStatus incomingStatus = switch (result.outcome()) {
            case FILLED -> OrderStatus.FILLED;
            case RESTING -> result.filledQuantity() > 0 ? OrderStatus.PARTIALLY_FILLED : OrderStatus.OPEN;
            case EXPIRED -> OrderStatus.EXPIRED;
            case REJECTED -> OrderStatus.REJECTED;
        };
        store.update(result.orderId(), o -> o.withStatus(incomingStatus, result.rejectReason(), now));
    }

    @Override
    public void onCancelResult(CancelResult result) {
        // Not cancelled = it filled before the cancel reached the engine. Its trades already set the status.
        if (result.cancelled()) {
            store.update(result.orderId(), o -> o.withStatus(OrderStatus.CANCELLED, null, clock.instant()));
        }
    }
}
