package com.stocks.strategy.live;

import com.stocks.engine.Side;
import com.stocks.strategy.Rule;

import java.time.Instant;

/**
 * A rule that trades with real (practice) money.
 *
 * @param seconds  length of a bar
 * @param cash     what is left of its budget, in paise. It only ever spends its own budget, not the trader's other money.
 * @param quantity shares it has bought and not sold yet. The trader may own more of them; those are not its business.
 * @param lastBar  the newest bar it has decided on
 */
public record LiveStrategy(long id, String trader, String symbol, Rule rule, int seconds, long budget, long cash,
                           long quantity, long lastBar, Status status, String reason, Instant createdAt) {

    public enum Status {
        RUNNING,
        /** By the trader. */
        STOPPED,
        /** By us, because an order was refused. See reason. */
        FAILED
    }

    /**
     * An order it has decided on.
     *
     * @param orderId null until order-service has answered
     * @param filled  null until the outcome is known
     */
    public record Decision(String requestId, long strategyId, Side side, long quantity, Long orderId, Long filled,
                           Long value, Instant at) {
    }
}
