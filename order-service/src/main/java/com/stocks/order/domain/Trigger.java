package com.stocks.order.domain;

import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;

import java.time.Instant;

/**
 * An order that waits OUTSIDE the order book until the price gets somewhere: a stop-loss, a target, or both.
 * (Zerodha calls it GTT, "good till triggered".)
 *
 * @param lowerPaise fires at this price or below, null = no lower side
 * @param upperPaise fires at this price or above, null = no upper side
 * @param forced     the exchange wants this, not the trader: borrowed shares are bought back before the security is used up
 * @param orderId    the order of the current attempt, null until it fired
 */
public record Trigger(long id, String traderId, String symbol, Side side, Purpose purpose,
                      boolean forced, long quantity, Long lowerPaise,
                      Long upperPaise, Status status, Long firedPaise, Long orderId, String reason,
                      Instant createdAt, Instant updatedAt) {

    public enum Status { WAITING, FIRED, DONE, FAILED, CANCELLED }
}
