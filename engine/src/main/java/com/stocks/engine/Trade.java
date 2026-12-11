package com.stocks.engine;

/**
 * An execution between a resting (maker) order and an incoming (aggressor/taker) order.
 *
 * @param tradeId       deterministic ID "SYMBOL-sequence": the same input always yields the same IDs,
 *                      which lets the ledger skip duplicates when the log is replayed
 * @param sequence      per-symbol trade counter starting at 1
 * @param price         in paise; always the maker's resting price
 * @param aggressorSide side of the incoming order that caused the trade
 * @param buyRemaining  buyer's unfilled quantity AFTER this trade (0 = buyer fully filled)
 * @param sellRemaining seller's unfilled quantity AFTER this trade
 */
public record Trade(
        String tradeId,
        String symbol,
        long sequence,
        long price,
        long quantity,
        long buyOrderId,
        long sellOrderId,
        Side aggressorSide,
        long buyRemaining,
        long sellRemaining) {
}
