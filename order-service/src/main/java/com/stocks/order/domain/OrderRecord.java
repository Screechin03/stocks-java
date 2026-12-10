package com.stocks.order.domain;

import com.stocks.engine.OrderType;
import com.stocks.engine.Side;

import java.time.Instant;

/**
 * The order service's view of an order: who owns it and what state it is in.
 * Immutable: every change produces a new record, so a reader on another thread can never see a half-updated order.
 *
 * Note this is a DIFFERENT class from the engine's Order. The engine only needs what affects matching;
 * the service also tracks ownership, status and timestamps.
 */
public record OrderRecord(
        long id,
        String traderId,
        String symbol,
        Side side,
        OrderType type,
        long pricePaise,
        long quantity,
        long filledQuantity,
        OrderStatus status,
        String rejectReason,
        Instant createdAt,
        Instant updatedAt) {

    public static OrderRecord newOrder(long id, String traderId, String symbol, Side side, OrderType type,
                                       long pricePaise, long quantity, Instant now) {
        return new OrderRecord(id, traderId, symbol, side, type, pricePaise, quantity, 0,
                OrderStatus.PENDING_NEW, null, now, now);
    }

    public OrderRecord withFill(long qty, Instant now) {
        long filled = filledQuantity + qty;
        if (filled > quantity) {
            throw new IllegalStateException("order " + id + " overfilled: " + filled + " > " + quantity);
        }
        OrderStatus next = filled == quantity ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
        return new OrderRecord(id, traderId, symbol, side, type, pricePaise, quantity, filled,
                next, rejectReason, createdAt, now);
    }

    public OrderRecord withStatus(OrderStatus next, String reason, Instant now) {
        return new OrderRecord(id, traderId, symbol, side, type, pricePaise, quantity, filledQuantity,
                next, reason, createdAt, now);
    }

    public boolean isActive() {
        return status.isActive();
    }
}
