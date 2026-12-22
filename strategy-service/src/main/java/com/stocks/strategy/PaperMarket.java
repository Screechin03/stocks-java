package com.stocks.strategy;

import com.stocks.engine.MatchingEngine;
import com.stocks.engine.Order;
import com.stocks.engine.Side;
import com.stocks.engine.Trade;

/**
 * Where backtest orders are filled: our REAL matching engine, with a made-up but plausible order book around the price.
 * A backtest that simply buys at the price on the chart is too kind. Here you pay half the spread, and a big order eats
 * its way through the book and gets worse and worse prices (slippage), exactly as in the live exchange.
 */
final class PaperMarket {

    /** Roughly what delivery trades cost in India: securities tax, exchange fees, stamp duty. */
    static final double COST = 0.001;
    private static final int LEVELS = 60;
    private static final long PAISE_PER_LEVEL = 2_00_000_00L;

    private static final String SYMBOL = "PAST";

    /** @param value what the shares cost or brought in, without costs */
    record Fill(long shares, long value, long costs) {

        long price() {
            return Math.round((double) value / shares);
        }
    }

    private PaperMarket() {
    }

    /** @return fewer shares than asked for if the book runs empty */
    static Fill trade(Side side, long shares, long price) {
        MatchingEngine engine = new MatchingEngine();
        long step = Math.max(5, price / 2000); // 0.05% between two levels
        long perLevel = Math.max(1, PAISE_PER_LEVEL / price);
        for (int i = 1; i <= LEVELS; i++) {
            long level = side == Side.BUY ? price + i * step : Math.max(1, price - i * step);
            engine.submit(Order.limit(i, SYMBOL, side == Side.BUY ? Side.SELL : Side.BUY, level, perLevel));
        }
        long value = 0;
        long filled = 0;
        for (Trade t : engine.submit(Order.market(LEVELS + 1, SYMBOL, side, shares)).trades()) {
            value += t.price() * t.quantity();
            filled += t.quantity();
        }
        return new Fill(filled, value, Math.round(value * COST));
    }
}
