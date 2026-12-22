package com.stocks.options.pricing;

/**
 * Implied volatility by strike and expiry: the one number in Black-Scholes that can't be observed, so the market's prices
 * are turned back into it. Real markets show two patterns, and this SYNTHETIC surface copies both:
 *
 *  - skew and smile: protection against a crash is in demand, so strikes below the price carry a higher volatility than
 *    strikes above it, and both far ends rise a little (an equity index looks like a lopsided smile);
 *  - term structure: the next few days are more nervous than the average of the coming months.
 *
 * The numbers are chosen to look like NIFTY (India VIX around 13). They are not fitted to real prices: say so on screen.
 */
public final class Surface {

    private static final double LONG_RUN = 0.125;
    private static final double SHORT_EXTRA = 0.035;
    private static final double FADES_IN_YEARS = 14 / 365.0;
    private static final double SKEW = 0.08;
    private static final double SMILE = 0.02;
    /** the smile is flat beyond this many standard deviations, where options are worth almost nothing anyway */
    private static final double WINGS = 5;
    private static final double SHORTEST = 1 / (365.0 * 24 * 60); // a minute: below that, nothing is defined

    private Surface() {
    }

    /** Volatility for a strike at the money, by time left. */
    public static double atTheMoney(double years) {
        return LONG_RUN + SHORT_EXTRA * Math.exp(-years / FADES_IN_YEARS);
    }

    public static double vol(double spot, double strike, double years) {
        return vol(spot, strike, years, 1);
    }

    /** @param fear the whole surface, as a multiple of the usual: a nervous market expects bigger moves at every strike */
    public static double vol(double spot, double strike, double years, double fear) {
        double base = atTheMoney(years) * fear;
        // How far away the strike is, in standard deviations of the move expected until expiry: that makes one smile
        // fit every expiry.
        double away = Math.log(strike / spot) / (base * Math.sqrt(Math.max(years, SHORTEST)));
        double x = Math.max(-WINGS, Math.min(WINGS, away));
        return base * (1 - SKEW * x + SMILE * x * x);
    }
}
