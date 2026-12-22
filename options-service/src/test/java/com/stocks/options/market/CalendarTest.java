package com.stocks.options.market;

import com.stocks.options.market.Calendar.Cycle;
import com.stocks.options.market.Calendar.Expiry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.stocks.options.pricing.BlackScholes.Kind.CALL;
import static com.stocks.options.pricing.BlackScholes.Kind.PUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CalendarTest {

    private static Instant india(String local) {
        return java.time.LocalDateTime.parse(local).atZone(Contract.INDIA).toInstant();
    }

    @Test
    void offersTheNextHourThreeTuesdaysAndTheMonthly() {
        // Sunday 20 December 2026, 11:55 in India
        List<Expiry> e = Calendar.expiries(india("2026-12-20T11:55"));
        assertEquals(List.of(
                new Expiry(india("2026-12-20T13:00"), Cycle.HOURLY), // 12:00 is only 5 minutes away
                new Expiry(india("2026-12-22T15:30"), Cycle.WEEKLY),
                new Expiry(india("2026-12-29T15:30"), Cycle.WEEKLY),
                new Expiry(india("2027-01-05T15:30"), Cycle.WEEKLY),
                new Expiry(india("2027-01-26T15:30"), Cycle.MONTHLY)), e);
    }

    @Test
    void onATuesdayAfternoonTheWeekMovesOn() {
        List<Expiry> e = Calendar.expiries(india("2026-12-22T15:25"));
        assertEquals(india("2026-12-29T15:30"), e.get(1).at(), "today's expiry is 5 minutes away: too close");
        assertEquals(india("2026-12-22T16:00"), e.get(0).at(), "35 minutes away: fine");
    }

    @Test
    void theMonthlyReplacesAWeeklyOnTheSameDay() {
        List<Expiry> e = Calendar.expiries(india("2027-01-14T10:00")); // the last Tuesday of February is 23 Feb
        assertEquals(List.of(Cycle.HOURLY, Cycle.WEEKLY, Cycle.WEEKLY, Cycle.WEEKLY, Cycle.MONTHLY), e.stream().map(Expiry::cycle).toList());
        assertEquals(india("2027-02-23T15:30"), e.getLast().at());
    }

    @Test
    void strikesSurroundThePrice() {
        List<Long> strikes = Calendar.strikes(2_565_045, 10_000);
        assertEquals(21, strikes.size());
        assertEquals(2_570_000, strikes.get(10), "the nearest one is in the middle");
        assertEquals(2_470_000, strikes.getFirst());
    }

    @Test
    void namesAreReadableAndGoBothWays() {
        Contract c = new Contract("NIFTY50", india("2026-12-29T15:30"), 2_600_000, CALL);
        assertEquals("NIFTY50-2612291530-26000-C", c.name());
        assertEquals(c, Contract.parse(c.name()));
        assertEquals(PUT, Contract.parse("NIFTY50-2612291530-26000-P").kind());
        assertThrows(IllegalArgumentException.class, () -> Contract.parse("NIFTY50-2612291530-026000-C"), "one name per contract");
        assertThrows(IllegalArgumentException.class, () -> Contract.parse("NIFTY50-2613291530-26000-C"));
        assertThrows(IllegalArgumentException.class, () -> Contract.parse("TCS"));
        assertEquals(3_500, Contract.parse("NIFTY50-2612291530-26000-C").payout(2_603_500), "₹35 per unit");
        assertEquals(0, Contract.parse("NIFTY50-2612291530-26000-P").payout(2_603_500));
    }
}
