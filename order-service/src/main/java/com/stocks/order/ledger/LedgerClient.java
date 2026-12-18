package com.stocks.order.ledger;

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

    /** @param holdPricePaise BUY: price per share to reserve. SELL: ignored (0). */
    record HoldRequest(long orderId, String owner, String symbol, Side side, long quantity, long holdPricePaise) {
    }

    enum HoldOutcome {
        HELD, INSUFFICIENT_FUNDS
    }

    class LedgerUnavailableException extends RuntimeException {
        public LedgerUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
