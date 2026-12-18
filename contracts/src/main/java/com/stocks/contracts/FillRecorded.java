package com.stocks.contracts;

import java.time.Instant;

/**
 * A message on the "fills" topic: one trader's side of one settled trade.
 *
 * The engine's TradeExecuted knows order IDs, not people. Only the ledger knows whose orders they were, so the ledger
 * publishes this after settling.
 *
 * @param fillId unique and increasing; consumers use it as the key, so receiving a fill twice changes nothing
 */
public record FillRecorded(long fillId, String tradeId, long orderId, String trader, String symbol, Side side,
                           long quantity, long pricePaise, Instant at) {
}
