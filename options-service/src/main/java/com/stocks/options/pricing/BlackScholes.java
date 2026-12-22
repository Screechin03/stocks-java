package com.stocks.options.pricing;

/**
 * The price of a European option (it can only be used on its expiry day) when the log of the price moves like a random
 * walk with volatility σ, and money earns the rate r without risk.
 *
 * The idea behind the formula: a call can be copied exactly with Δ shares and some borrowed money, readjusted all the
 * time. Whatever costs the same to copy must cost the same to buy, so nobody's opinion about the direction matters.
 *
 * Units: prices in any one unit (we use paise), times in years, rate and volatility per year (0.065 = 6.5%).
 */
public final class BlackScholes {

    public enum Kind { CALL, PUT }

    /**
     * How the price reacts, in words a trader uses:
     *
     * @param delta        price change per 1 of the underlying. Also roughly the chance to end up in the money.
     * @param gamma        change of delta per 1 of the underlying
     * @param thetaPerDay  price change from one more day passing, with nothing else moving. Usually negative.
     * @param vegaPerPoint price change if volatility rises by one point (from 13% to 14%)
     */
    public record Greeks(double delta, double gamma, double thetaPerDay, double vegaPerPoint) {
    }

    private BlackScholes() {
    }

    public static double price(Kind kind, double spot, double strike, double years, double rate, double vol) {
        if (years <= 0 || vol <= 0) {
            return intrinsic(kind, spot, strike);
        }
        double root = vol * Math.sqrt(years);
        double d1 = (Math.log(spot / strike) + (rate + vol * vol / 2) * years) / root;
        double d2 = d1 - root;
        double discounted = strike * Math.exp(-rate * years);
        double value = kind == Kind.CALL
                ? spot * Normal.cdf(d1) - discounted * Normal.cdf(d2)
                : discounted * Normal.cdf(-d2) - spot * Normal.cdf(-d1);
        return Math.max(0, value); // far from the money, two almost equal numbers can differ by a hair below 0
    }

    public static double intrinsic(Kind kind, double spot, double strike) {
        return Math.max(0, kind == Kind.CALL ? spot - strike : strike - spot);
    }

    public static Greeks greeks(Kind kind, double spot, double strike, double years, double rate, double vol) {
        if (years <= 0 || vol <= 0) {
            boolean in = kind == Kind.CALL ? spot > strike : spot < strike;
            return new Greeks(in ? (kind == Kind.CALL ? 1 : -1) : 0, 0, 0, 0);
        }
        double sqrt = Math.sqrt(years);
        double root = vol * sqrt;
        double d1 = (Math.log(spot / strike) + (rate + vol * vol / 2) * years) / root;
        double d2 = d1 - root;
        double discounted = strike * Math.exp(-rate * years);
        double bell = Normal.density(d1);
        double decay = -spot * bell * vol / (2 * sqrt);
        double delta = kind == Kind.CALL ? Normal.cdf(d1) : Normal.cdf(d1) - 1;
        double theta = kind == Kind.CALL
                ? decay - rate * discounted * Normal.cdf(d2)
                : decay + rate * discounted * Normal.cdf(-d2);
        return new Greeks(delta, bell / (spot * root), theta / 365, spot * bell * sqrt / 100);
    }
}
