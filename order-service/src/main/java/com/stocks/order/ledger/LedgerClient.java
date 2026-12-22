package com.stocks.order.ledger;

import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;

/**
 * The order service's view of the ledger. An interface so unit tests can use a fake and integration tests a mock.
 */
public interface LedgerClient {

    /**
     * Reserves cash (buy) or shares (sell) for an order. Safe to retry: the ledger dedupes by orderId.
     *
     * @throws LedgerUnavailableException ledger down or too slow; the order must not proceed
     */
    HoldOutcome placeHold(HoldRequest request);

    /**
     * Give back a hold whose order never got recorded. Also works if the hold request is still in flight.
     *
     * @throws LedgerUnavailableException try again later
     */
    void releaseHold(long orderId);

    /** @param holdPricePaise NORMAL buy or SHORT: the highest price it could trade at. Otherwise ignored (0). */
    record HoldRequest(long orderId, String owner, String symbol, Side side, Purpose purpose, long quantity, long holdPricePaise) {

        public HoldRequest(long orderId, String owner, String symbol, Side side, long quantity, long holdPricePaise) {
            this(orderId, owner, symbol, side, Purpose.NORMAL, quantity, holdPricePaise);
        }
    }

    enum HoldOutcome {
        HELD, INSUFFICIENT_FUNDS,
        /** can't borrow shares of something they still own */
        OWNS_SHARES,
        /** can't give back more than they borrowed */
        NOTHING_TO_BUY_BACK
    }

    class LedgerUnavailableException extends RuntimeException {
        public LedgerUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
