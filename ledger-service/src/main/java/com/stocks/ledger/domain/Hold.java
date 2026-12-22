package com.stocks.ledger.domain;

import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.ledger.domain.Journal.EntryType;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;

import java.util.List;

/**
 * What one order has reserved.
 *
 * @param holdPricePaise BUY: price per share the hold was sized at. SHORT: deposit per share. Otherwise unused (0).
 * @param openQuantity   shares not yet settled or released
 */
public record Hold(long orderId, String owner, String symbol, Side side, Purpose purpose, long holdPricePaise,
                   long quantity, long openQuantity) {

    public static final String CASH = "INR";

    public Hold {
        if (purpose == Purpose.SHORT && side != Side.SELL || purpose == Purpose.COVER && side != Side.BUY) {
            throw new IllegalArgumentException(purpose + " does not go with " + side);
        }
    }

    public Hold(long orderId, String owner, String symbol, Side side, long holdPricePaise, long quantity, long openQuantity) {
        this(orderId, owner, symbol, side, Purpose.NORMAL, holdPricePaise, quantity, openQuantity);
    }

    /**
     * The postings that reserve what {@code shares} shares of this order need. With a negative number they do the
     * opposite, which is exactly what giving it back means.
     */
    List<Posting> reserve(long shares) {
        return switch (purpose) {
            case NORMAL -> side == Side.BUY ? fromAvailableToHeld(CASH, value(shares)) : fromAvailableToHeld(symbol, shares);
            case SHORT -> List.of( // borrow the shares, and from here on it is a normal sell order
                    Posting.borrowed(owner, symbol, -shares), Posting.held(owner, symbol, shares),
                    Posting.available(owner, CASH, -value(shares)), Posting.held(owner, CASH, value(shares)));
            case COVER -> List.of(); // paid from the collateral, which is locked already
        };
    }

    private List<Posting> fromAvailableToHeld(String asset, long amount) {
        return List.of(Posting.available(owner, asset, -amount), Posting.held(owner, asset, amount));
    }

    EntryType entry(EntryType usual) {
        return purpose == Purpose.COVER ? EntryType.NOTE : usual;
    }

    long value(long shares) {
        return Math.multiplyExact(shares, holdPricePaise);
    }

    Hold consume(long shares) {
        if (shares > openQuantity) {
            throw new LedgerInvariantException("order " + orderId + " has " + openQuantity + " open shares, not " + shares);
        }
        return new Hold(orderId, owner, symbol, side, purpose, holdPricePaise, quantity, openQuantity - shares);
    }
}
