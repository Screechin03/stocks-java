package com.stocks.simulator;

/**
 * How one of our own markets behaves, as a player has set it. 1 means: as it was made.
 * Real markets have none of these: their price comes from outside.
 *
 * @param volatility     how much the fair price wanders by itself, 0.2 to 5 times. Uncertainty: news, rumours, nerves.
 * @param trendPerMinute percent per minute the price drifts, -2 to 2. A growing or shrinking economy, sped up a lot.
 * @param liquidity      how many shares the market maker shows at each price, 0.2 to 5 times. Thin or deep markets.
 * @param spread         how far apart its prices are, 1 to 10 times. Also the gap between the best bid and ask.
 * @param activity       how often the crowd trades, 0 to 5 times. 0 = only the market maker and you are left.
 */
public record Dials(double volatility, double trendPerMinute, double liquidity, double spread, double activity) {

    public static final Dials NORMAL = new Dials(1, 0, 1, 1, 1);

    public Dials {
        within("volatility", volatility, 0.2, 5);
        within("trendPerMinute", trendPerMinute, -2, 2);
        within("liquidity", liquidity, 0.2, 5);
        within("spread", spread, 1, 10);
        within("activity", activity, 0, 5);
    }

    private static void within(String name, double value, double min, double max) {
        if (!(value >= min && value <= max)) { // also refuses NaN
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
    }
}
