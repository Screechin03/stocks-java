package com.stocks.contracts;

/**
 * What a trader wants with an order, besides buying or selling. The matching engine never sees this: to a buyer it makes
 * no difference whether the shares on the other side are owned or borrowed. Only the ledger has to know.
 */
public enum Purpose {
    /** Buy with your own money, sell your own shares. */
    NORMAL,
    /** Sell shares you don't have: they are borrowed first. You earn when the price falls. */
    SHORT,
    /** Buy shares to give borrowed ones back. */
    COVER
}
