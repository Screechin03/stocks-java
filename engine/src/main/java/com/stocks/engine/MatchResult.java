package com.stocks.engine;

import java.util.List;

/**
 * What happened to one submitted order. Downstream services need all of it:
 * the ledger settles {@code trades} and releases the hold on {@code expiredQuantity}.
 */
public record MatchResult(
        long orderId,
        Outcome outcome,
        List<Trade> trades,
        long filledQuantity,
        long restingQuantity,
        long expiredQuantity,
        String rejectReason) {

    public enum Outcome {
        /** Completely filled; nothing left. */
        FILLED,
        /** Limit order with an unfilled remainder now resting in the book (may have partly filled first). */
        RESTING,
        /** Market order that could not be fully filled; the remainder was dropped. */
        EXPIRED,
        /** Not accepted at all (e.g. duplicate order ID). */
        REJECTED
    }

    public MatchResult {
        trades = List.copyOf(trades); // defensive, immutable copy
    }

    static MatchResult rejected(long orderId, String reason) {
        return new MatchResult(orderId, Outcome.REJECTED, List.of(), 0, 0, 0, reason);
    }
}
