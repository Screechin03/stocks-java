package com.stocks.options.pricing;

import com.stocks.options.market.Calendar;
import com.stocks.options.market.Contract;
import com.stocks.options.market.Dealer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.stocks.options.pricing.BlackScholes.Kind.CALL;
import static com.stocks.options.pricing.BlackScholes.Kind.PUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A made-up surface must still be one that nobody could earn free money from. Three classic checks on the whole board,
 * at several moments of the week, in mid prices.
 */
class SurfaceTest {

    private static final long SPOT = 2_565_045;
    private static final long STEP = 10_000;
    /** a millionth of a paisa: far from the money the formula subtracts two almost equal numbers */
    private static final double TINY = 1e-6;

    private static double mid(BlackScholes.Kind kind, long strike, Instant expiry, Instant now) {
        double years = Dealer.years(now, expiry);
        return BlackScholes.price(kind, SPOT, strike, years, Dealer.RATE, Surface.vol(SPOT, strike, years));
    }

    @Test
    void theBoardHasNoFreeMoney() {
        for (Instant now : List.of(Instant.parse("2026-12-20T06:28:00Z"), Instant.parse("2026-12-22T09:49:00Z"), Instant.parse("2026-12-24T23:59:00Z"))) {
            List<Calendar.Expiry> expiries = Calendar.expiries(now);
            List<Long> strikes = Calendar.strikes(SPOT, STEP);
            for (Calendar.Expiry e : expiries) {
                for (int i = 1; i < strikes.size() - 1; i++) {
                    long k = strikes.get(i);
                    double left = mid(CALL, strikes.get(i - 1), e.at(), now), here = mid(CALL, k, e.at(), now), right = mid(CALL, strikes.get(i + 1), e.at(), now);
                    // 1. A higher strike can't cost more: the right to buy at more is worth less.
                    assertTrue(here <= left + TINY, "calls fall with the strike " + k + " " + e);
                    // 2. Butterfly: buy one below and one above, sell two in the middle. That never pays less than 0, so can't cost less.
                    assertTrue(left - 2 * here + right >= -0.5, "butterfly " + k + " " + e + ": " + (left - 2 * here + right));
                    double putLeft = mid(PUT, strikes.get(i - 1), e.at(), now), put = mid(PUT, k, e.at(), now);
                    assertTrue(put >= putLeft - TINY, "puts rise with the strike " + k + " " + e);
                }
            }
            // 3. Calendar: more time can't be worth less, for the same strike.
            for (long k : strikes) {
                for (int j = 1; j < expiries.size(); j++) {
                    assertTrue(mid(CALL, k, expiries.get(j).at(), now) >= mid(CALL, k, expiries.get(j - 1).at(), now) - 0.5,
                            "calendar " + k + " " + expiries.get(j));
                }
            }
        }
    }

    @Test
    void looksLikeAnIndex() {
        double years = 7 / 365.0;
        assertEquals(0.155, Surface.atTheMoney(1 / 8760.0), 0.01, "the next hour is nervous");
        assertEquals(0.13, Surface.atTheMoney(30 / 365.0), 0.01, "a month is calm");
        assertTrue(Surface.vol(SPOT, SPOT * 0.95, years) > Surface.vol(SPOT, SPOT * 1.05, years), "crash protection costs more");
    }

    @Test
    void theDealerBuysBelowAndSellsAbove() {
        Instant now = Instant.parse("2026-12-20T06:28:00Z");
        Contract atm = new Contract("NIFTY50", Instant.parse("2026-12-22T10:00:00Z"), 2_570_000, CALL);
        Dealer.Quote q = Dealer.quote(atm, SPOT, now);
        assertTrue(q.bid() < q.mid() && q.mid() < q.ask(), q.toString());
        assertEquals(0, q.bid() % 5);
        assertEquals(0, q.ask() % 5);
        assertEquals(0.02, (q.ask() - q.bid()) / (double) q.mid(), 0.002, "about 1% each way");
        Contract far = new Contract("NIFTY50", Instant.parse("2026-12-20T07:30:00Z"), 2_000_000, CALL);
        Dealer.Quote deep = Dealer.quote(far, SPOT, now);
        assertEquals(SPOT - 2_000_000, deep.mid(), 200, "deep in the money: worth what it pays, nearly");
    }
}
