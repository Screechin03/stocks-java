package com.stocks.ledger.domain;

public final class LedgerExceptions {

    private LedgerExceptions() {
    }

    /** A posting would make a customer balance negative. Expected and normal: the order is simply rejected. */
    public static class InsufficientFundsException extends RuntimeException {
        public InsufficientFundsException(String owner, String asset) {
            super("insufficient " + asset + " for " + owner);
        }
    }

    /** The trader can't borrow shares, or can't give that many back. Also normal. */
    public static class ShortNotPossibleException extends RuntimeException {
        private final String code;

        public ShortNotPossibleException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** The order service gave up on this order before its hold arrived. The hold must not be placed any more. */
    public static class HoldVoidedException extends RuntimeException {
        public HoldVoidedException(long orderId) {
            super("order " + orderId + " was abandoned; hold refused");
        }
    }

    /** An engine event refers to an order the ledger has no hold for. Should never happen: needs a human. */
    public static class MissingHoldException extends RuntimeException {
        public MissingHoldException(long orderId) {
            super("no hold for order " + orderId);
        }
    }

    /** The books would become inconsistent (e.g. releasing more than is held). Should never happen: needs a human. */
    public static class LedgerInvariantException extends RuntimeException {
        public LedgerInvariantException(String message) {
            super(message);
        }
    }
}
