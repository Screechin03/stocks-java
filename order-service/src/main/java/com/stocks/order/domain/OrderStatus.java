package com.stocks.order.domain;

public enum OrderStatus {
    /** Accepted by the order service, not yet processed by the engine. */
    PENDING_NEW,
    /** Resting in the book, nothing filled yet. */
    OPEN,
    /** Resting in the book with some quantity filled. */
    PARTIALLY_FILLED,
    FILLED,
    CANCELLED,
    /** Market order whose remainder found no liquidity. */
    EXPIRED,
    REJECTED;

    /** Can this order still trade (and therefore be cancelled)? */
    public boolean isActive() {
        return this == PENDING_NEW || this == OPEN || this == PARTIALLY_FILLED;
    }
}
