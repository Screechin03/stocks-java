package com.stocks.order.domain;

import com.stocks.contracts.OrderType;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;

import java.time.Instant;

/**
 * The order service's view of an order: who owns it and what state it is in.
 * Immutable: every change produces a new record, so a reader on another thread never sees a half-updated order.
 *
 * {@code lastSequence} is the idempotency guard. Engine events for one symbol have strictly increasing sequence
 * numbers; we remember the last one applied to this order and ignore anything not newer. Kafka is at-least-once,
 * so duplicates WILL happen (consumer crash before committing its offset); this makes them harmless.
 */
public record OrderRecord(
        long id,
        String traderId,
        String symbol,
        Side side,
        Purpose purpose,
        OrderType type,
        long pricePaise,
        long quantity,
        long filledQuantity,
        OrderStatus status,
        String rejectReason,
        long lastSequence,
        Instant createdAt,
        Instant updatedAt) {

    public static OrderRecord newOrder(long id, String traderId, String symbol, Side side, OrderType type,
                                       long pricePaise, long quantity, Instant now) {
        return newOrder(id, traderId, symbol, side, Purpose.NORMAL, type, pricePaise, quantity, now);
    }

    public static OrderRecord newOrder(long id, String traderId, String symbol, Side side, Purpose purpose, OrderType type,
                                       long pricePaise, long quantity, Instant now) {
        return new OrderRecord(id, traderId, symbol, side, purpose, type, pricePaise, quantity, 0,
                OrderStatus.PENDING_NEW, null, 0, now, now);
    }

    /** A trade involving this order; {@code remaining} is this order's unfilled quantity after the trade. */
    public OrderRecord applyTrade(long remaining, long sequence, Instant now) {
        if (sequence <= lastSequence) {
            return this; // duplicate or stale: already applied
        }
        OrderStatus next = remaining == 0 ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
        return with(quantity - remaining, next, rejectReason, sequence, now);
    }

    /** The engine's verdict on this order. Filled = everything that is neither still resting nor released. */
    public OrderRecord applyUpdate(OrderStatus next, long remaining, long released, String reason,
                                   long sequence, Instant now) {
        if (sequence <= lastSequence) {
            return this;
        }
        return with(quantity - remaining - released, next, reason, sequence, now);
    }

    public boolean isActive() {
        return status.isActive();
    }

    private OrderRecord with(long filled, OrderStatus next, String reason, long sequence, Instant now) {
        return new OrderRecord(id, traderId, symbol, side, purpose, type, pricePaise, quantity, filled,
                next, reason, sequence, createdAt, now);
    }
}
