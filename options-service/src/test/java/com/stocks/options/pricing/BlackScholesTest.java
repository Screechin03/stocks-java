package com.stocks.options.pricing;

import com.stocks.options.pricing.BlackScholes.Greeks;
import org.junit.jupiter.api.Test;

import static com.stocks.options.pricing.BlackScholes.Kind.CALL;
import static com.stocks.options.pricing.BlackScholes.Kind.PUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlackScholesTest {

    @Test
    void theNormalCurveHasTheKnownValues() {
        assertEquals(0.5, Normal.cdf(0), 1e-15);
        assertEquals(0.841344746068543, Normal.cdf(1), 1e-13);
        assertEquals(0.022750131948179, Normal.cdf(-2), 1e-13);
        assertEquals(0.975002104851780, Normal.cdf(1.96), 1e-13);
        assertEquals(1, Normal.cdf(-3.3) + Normal.cdf(3.3), 1e-14, "symmetric");
    }

    /** The example every textbook has: John Hull, Options, Futures, and Other Derivatives, example 15.6. */
    @Test
    void hullsExample() {
        assertEquals(4.76, BlackScholes.price(CALL, 42, 40, 0.5, 0.1, 0.2), 0.005);
        assertEquals(0.81, BlackScholes.price(PUT, 42, 40, 0.5, 0.1, 0.2), 0.005);
    }

    /** A call minus a put with the same strike is the same as owning the share and owing the strike: C - P = S - K·e^(-rT). */
    @Test
    void putCallParityHoldsEverywhere() {
        for (double strike = 20_000; strike <= 30_000; strike += 500) {
            for (double years : new double[]{1 / 8760.0, 7 / 365.0, 0.25, 1}) {
                double call = BlackScholes.price(CALL, 25_650, strike, years, 0.065, 0.14);
                double put = BlackScholes.price(PUT, 25_650, strike, years, 0.065, 0.14);
                assertEquals(25_650 - strike * Math.exp(-0.065 * years), call - put, 1e-7, strike + " " + years);
            }
        }
    }

    /** Each Greek is a slope of the price, so it must match the slope measured by nudging one input a little. */
    @Test
    void greeksAreTheSlopesOfThePrice() {
        double s = 25_650, k = 26_000, t = 14 / 365.0, r = 0.065, v = 0.14;
        for (BlackScholes.Kind kind : BlackScholes.Kind.values()) {
            Greeks g = BlackScholes.greeks(kind, s, k, t, r, v);
            double h = 1;
            assertEquals((BlackScholes.price(kind, s + h, k, t, r, v) - BlackScholes.price(kind, s - h, k, t, r, v)) / (2 * h), g.delta(), 1e-6);
            double up = BlackScholes.greeks(kind, s + h, k, t, r, v).delta(), down = BlackScholes.greeks(kind, s - h, k, t, r, v).delta();
            assertEquals((up - down) / (2 * h), g.gamma(), 1e-8);
            double day = 1 / 365.0;
            assertEquals((BlackScholes.price(kind, s, k, t - day / 100, r, v) - BlackScholes.price(kind, s, k, t, r, v)) * 100, g.thetaPerDay(), 0.05);
            assertEquals((BlackScholes.price(kind, s, k, t, r, v + 0.0005) - BlackScholes.price(kind, s, k, t, r, v - 0.0005)) * 10, g.vegaPerPoint(), 1e-4);
        }
        assertTrue(BlackScholes.greeks(CALL, s, k, t, r, v).thetaPerDay() < 0, "time costs the holder");
    }

    @Test
    void atExpiryOnlyTheIntrinsicValueIsLeft() {
        assertEquals(350, BlackScholes.price(CALL, 26_350, 26_000, 0, 0.065, 0.14));
        assertEquals(0, BlackScholes.price(PUT, 26_350, 26_000, 0, 0.065, 0.14));
    }
}
