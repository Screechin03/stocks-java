package com.stocks.marketdata;

/**
 * One trading day of one symbol, as numbers. Nothing here needs the list of trades: each value can be updated from the
 * previous value and ONE new trade, in constant time and constant memory. (Ask yourself which statistics can't be done
 * this way: the median, for example.)
 *
 * @param previousClose last price of the day before, 0 if unknown
 * @param turnover      sum of price × quantity. turnover / volume = VWAP, the average price everybody paid
 * @param bought        shares where the BUYER was in a hurry, i.e. took the price a waiting seller asked
 */
record DayStats(long day, long previousClose, long open, long high, long low, long volume, long turnover, long bought) {

    static DayStats first(long day, long previousClose, long price) {
        return new DayStats(day, previousClose, price, price, price, 0, 0, 0);
    }

    DayStats withTrade(long price, long quantity, boolean buyerInAHurry) {
        return new DayStats(day, previousClose, open, Math.max(high, price), Math.min(low, price), volume + quantity,
                turnover + price * quantity, bought + (buyerInAHurry ? quantity : 0));
    }
}
