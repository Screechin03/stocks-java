package com.stocks.options.deals;

/** The ledger-service, the only place where money and options really move. Both calls are safe to repeat. */
public interface Ledger {

    /** The owner gives one thing and gets another; the exchange is the other side. The reference makes a repeat harmless. */
    void exchange(String reference, String owner, String gives, long givesAmount, String gets, long getsAmount);

    /** Takes the asset from everybody who holds it and pays `paisePerPiece` for each. Returns how many were paid. */
    int redeem(String asset, long paisePerPiece);

    /** The ledger said no (not enough cash, not enough options). Nothing moved. */
    class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }
}
