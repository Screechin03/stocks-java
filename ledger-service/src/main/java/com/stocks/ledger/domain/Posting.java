package com.stocks.ledger.domain;

import java.util.Comparator;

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
        /** Money that secures borrowed shares. */
        MARGIN,
        /** Shares the trader owes. Zero or negative, never positive. */
        BORROWED,
        /** The outside world (deposits come from here). May go negative. */
        EXTERNAL;

        boolean allows(long balance) {
            return switch (this) {
                case EXTERNAL -> true;
                case BORROWED -> balance <= 0;
                case AVAILABLE, HELD, MARGIN -> balance >= 0;
            };
        }
    }

    public record AccountKey(String owner, String asset, AccountKind kind) implements Comparable<AccountKey> {

        private static final Comparator<AccountKey> ORDER = Comparator.comparing(AccountKey::owner)
                .thenComparing(AccountKey::asset).thenComparing(AccountKey::kind);

        @Override
        public int compareTo(AccountKey other) {
            return ORDER.compare(this, other);
        }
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

    static Posting margin(String owner, long paise) {
        return new Posting(owner, Hold.CASH, AccountKind.MARGIN, paise);
    }

    static Posting borrowed(String owner, String symbol, long shares) {
        return new Posting(owner, symbol, AccountKind.BORROWED, shares);
    }

    public static Posting external(String asset, long amount) {
        return new Posting("SYSTEM", asset, AccountKind.EXTERNAL, amount);
    }
}
