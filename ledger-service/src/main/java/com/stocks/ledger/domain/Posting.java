package com.stocks.ledger.domain;

/**
 * One line of a journal entry: move {@code amount} (signed, smallest unit) into or out of one account.
 * A journal entry is a list of postings whose amounts sum to zero for each asset.
 */
public record Posting(String owner, String asset, AccountKind kind, long amount) {

    public enum AccountKind {
        /** Free to use. */
        AVAILABLE,
        /** Reserved for open orders. */
        HELD,
        /** The outside world (deposits come from here). May go negative; customer accounts never can. */
        EXTERNAL
    }

    public record AccountKey(String owner, String asset, AccountKind kind) {
    }

    public AccountKey account() {
        return new AccountKey(owner, asset, kind);
    }

    public static Posting available(String owner, String asset, long amount) {
        return new Posting(owner, asset, AccountKind.AVAILABLE, amount);
    }

    public static Posting held(String owner, String asset, long amount) {
        return new Posting(owner, asset, AccountKind.HELD, amount);
    }

    public static Posting external(String asset, long amount) {
        return new Posting("SYSTEM", asset, AccountKind.EXTERNAL, amount);
    }
}
