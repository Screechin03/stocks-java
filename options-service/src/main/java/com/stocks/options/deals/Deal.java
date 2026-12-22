package com.stocks.options.deals;

import java.time.Instant;

/**
 * One trade with the dealer.
 *
 * PENDING: written down, the ledger is being asked (or will be asked again, see Sweeper).
 * DONE:    the ledger moved the money and the option. REFUSED: the ledger said no; nothing moved.
 */
public record Deal(long id, String requestId, String trader, String contract, Instant expiresAt, Side side, long quantity,
                   long pricePaise, long spotPaise, Status status, String reason, Instant createdAt, Instant updatedAt) {

    public enum Side { BUY, SELL }

    public enum Status { PENDING, DONE, REFUSED }

    public long valuePaise() {
        return Math.multiplyExact(quantity, pricePaise);
    }
}
