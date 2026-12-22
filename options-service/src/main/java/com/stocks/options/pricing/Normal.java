package com.stocks.options.pricing;

/** The standard normal distribution: the bell curve that Black-Scholes assumes for the log of the future price. */
public final class Normal {

    private static final double LOG_SQRT_TWO_PI = 0.91893853320467274178;

    private Normal() {
    }

    public static double density(double x) {
        return Math.exp(-0.5 * x * x - LOG_SQRT_TWO_PI);
    }

    /**
     * The chance that a standard normal value is below x. Marsaglia's series (2004): x + x³/3 + x⁵/(3·5) + ..., added up
     * until a new term no longer changes the sum. About 15 correct digits, and no table of magic constants to copy wrong.
     */
    public static double cdf(double x) {
        if (x < -8) return 0;
        if (x > 8) return 1;
        double sum = x;
        double before = 0;
        double term = x;
        double squared = x * x;
        for (int i = 3; sum != before; i += 2) {
            before = sum;
            term *= squared / i;
            sum += term;
        }
        return 0.5 + sum * density(x);
    }
}
