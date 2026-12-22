package com.stocks.strategy;

/**
 * Decides, after every bar, what it wants to own. THE STRATEGY PATTERN: the backtest and the live runner work with this
 * interface and don't know which rule is behind it.
 *
 * Two things are left out on purpose:
 *  - It gets ONE bar at a time, never the list. So it can't peek at tomorrow's price by accident ("look-ahead"), the
 *    classic mistake that makes a backtest look brilliant and lose money in real life.
 *  - It says what it WANTS, not "buy now". If an order gets lost, the wish is still there after the next bar, and it is
 *    simply tried again. ("Level-triggered" instead of "edge-triggered". Kubernetes works the same way.)
 */
public interface Strategy {

    Wish onClose(Bar bar);

    enum Wish {
        /** Own as many shares as the budget allows. */
        SHARES,
        /** Own nothing. */
        CASH,
        /** No opinion: leave it as it is. Also the answer while there are too few bars to judge. */
        KEEP
    }
}
