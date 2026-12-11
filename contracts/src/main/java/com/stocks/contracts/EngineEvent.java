package com.stocks.contracts;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * A message on the "executions" topic: a FACT the engine has decided. Consumers never argue with it.
 *
 * Two properties make consumers safe against duplicates and replays:
 *  - {@code sequence} increases by 1 for every event of a symbol, and is deterministic (same input → same number).
 *    A consumer stores the last sequence it applied per order and ignores anything not newer.
 *  - Events carry ABSOLUTE state ("remaining = 2"), not deltas ("filled 3 more"). Applying "remaining = 2"
 *    twice gives the same result; applying "+3" twice corrupts the data.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "event")
@JsonSubTypes({
        @JsonSubTypes.Type(value = EngineEvent.TradeExecuted.class, name = "TRADE"),
        @JsonSubTypes.Type(value = EngineEvent.OrderUpdated.class, name = "ORDER")
})
public sealed interface EngineEvent {

    /** "SYMBOL-sequence", unique and deterministic. */
    String eventId();

    String symbol();

    long sequence();

    /**
     * One match between a buyer and a seller. Also tells each side how much it has left,
     * which is how a resting order learns it was (partly) filled.
     */
    record TradeExecuted(
            String eventId,
            String symbol,
            long sequence,
            String tradeId,
            long pricePaise,
            long quantity,
            long buyOrderId,
            long sellOrderId,
            Side aggressorSide,
            long buyRemaining,
            long sellRemaining) implements EngineEvent {
    }

    /**
     * The incoming order's final state after the engine processed it, or the result of a cancel.
     *
     * @param remainingQuantity still resting in the book
     * @param releasedQuantity  no longer live and never will trade (cancelled, expired or rejected).
     *                          The ledger (Phase 4) releases the funds hold on exactly this quantity.
     */
    record OrderUpdated(
            String eventId,
            String symbol,
            long sequence,
            long orderId,
            OrderState state,
            long remainingQuantity,
            long releasedQuantity,
            String reason) implements EngineEvent {
    }

    enum OrderState {
        OPEN, PARTIALLY_FILLED, FILLED, CANCELLED, EXPIRED, REJECTED
    }
}
