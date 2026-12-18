package com.stocks.ledger.domain;

import com.stocks.contracts.Side;

/**
 * What one order has reserved.
 *
 * @param holdPricePaise BUY: price per share the hold was sized at. SELL: unused (0).
 * @param openQuantity   shares not yet settled or released
 */
public record Hold(long orderId, String owner, String symbol, Side side, long holdPricePaise,
                   long quantity, long openQuantity) {

    public static final String CASH = "INR";

    /** A buy reserves cash; a sell reserves the shares being sold. */
    public String asset() {
        return side == Side.BUY ? CASH : symbol;
    }

    /** How much of {@link #asset()} {@code shares} shares of this order represent. */
    public long amountFor(long shares) {
        return side == Side.BUY ? Math.multiplyExact(shares, holdPricePaise) : shares;
    }
}
