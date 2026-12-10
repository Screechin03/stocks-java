package com.stocks.engine;

/**
 * @param cancelledQuantity the unfilled quantity removed from the book; the ledger releases the hold on exactly this
 */
public record CancelResult(long orderId, boolean cancelled, long cancelledQuantity) {

    static CancelResult notFound(long orderId) {
        return new CancelResult(orderId, false, 0);
    }
}
