package com.stocks.ledger.domain;

import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;

/**
 * Shares a trader has sold without owning them, and must give back one day.
 *
 * The danger: a share you own can lose 100% at most. A share you OWE can cost any amount, because a price can rise
 * without end. So the exchange keeps the money from the sale, plus a deposit of 20%, as security ("collateral"). And it
 * doesn't wait until that is used up: when only 10% more than today's price is left, it buys the shares back itself.
 *
 * Each position answers for itself only ("isolated margin"): the trader's other money is never touched. If the price
 * jumps so far that the collateral doesn't pay for the shares, the exchange pays the rest. That is what the 10% is for.
 *
 * @param quantity   sold and not given back
 * @param closing    of those: in an order that buys them back right now
 * @param collateral paise
 */
public record ShortPosition(String owner, String symbol, long quantity, long closing, long collateral, long version) {

    private static final int DEPOSIT_PERCENT = 20;
    private static final int SAFETY_PERCENT = 10;

    /** Deposit for one share at this price. Rounded up: never too little. */
    public static long depositPerShare(long pricePaise) {
        return Math.ceilDiv(Math.multiplyExact(pricePaise, DEPOSIT_PERCENT), 100);
    }

    ShortPosition opened(long shares, long addedCollateral) {
        return changed(quantity + shares, closing, Math.addExact(collateral, addedCollateral));
    }

    /** An order to buy shares back was placed (or, with a negative number, gave up). */
    ShortPosition nowClosing(long shares) {
        return changed(quantity, closing + shares, collateral);
    }

    /**
     * How much collateral is freed by giving shares back that cost {@code paid}. Normally their part of it. If that
     * isn't enough, the rest of the position has to help; whoever looks at the limit next will see a weaker position.
     */
    long freedBy(long shares, long paid) {
        long part = shares == quantity ? collateral : Math.multiplyExact(collateral, shares) / quantity;
        return Math.min(collateral, Math.max(part, paid));
    }

    ShortPosition closed(long shares, long freed) {
        return changed(quantity - shares, closing - shares, collateral - freed);
    }

    private ShortPosition changed(long quantity, long closing, long collateral) {
        if (closing < 0 || closing > quantity || collateral < 0 || (quantity == 0 && collateral != 0)) {
            throw new LedgerInvariantException("impossible short position of " + owner + " in " + symbol + ": "
                    + quantity + " borrowed, " + closing + " closing, collateral " + collateral);
        }
        return new ShortPosition(owner, symbol, quantity, closing, collateral, version + 1);
    }

    /** At this price or above, the shares are bought back. 0 if there is nothing to buy back. */
    public long limitPaise() {
        return quantity == 0 ? 0 : Math.multiplyExact(collateral, 100) / Math.multiplyExact(quantity, 100 + SAFETY_PERCENT);
    }
}
