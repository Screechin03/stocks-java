package com.stocks.simulator;

import com.stocks.simulator.Reference.Now;
import com.stocks.simulator.Reference.State;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReferenceTest {

    private static final Instant OPENS = Instant.parse("2026-12-18T03:45:00Z"); // 09:15 in India
    private static final Instant CLOSES = Instant.parse("2026-12-18T10:00:00Z");

    private static Reference nifty(Instant updated, Long... minutes) {
        return new Reference("^NSEI", "NIFTY 50", 2_572_855, 2_566_670, updated, OPENS, CLOSES, List.of(minutes));
    }

    @Test
    void whileTheMarketIsOpenThePriceIsTheRealOne() {
        Instant noon = Instant.parse("2026-12-18T06:30:00Z");
        assertEquals(new Now(2_572_855, State.LIVE, noon.minusSeconds(20)), nifty(noon.minusSeconds(20), 1L, 2L).at(noon, 10));
        assertEquals(State.LATE, nifty(noon.minusSeconds(600)).at(noon, 10).state(), "an old price must not pretend to be live");
    }

    @Test
    void whenItIsClosedTheLastSessionRunsAgain() {
        Reference r = nifty(CLOSES, 100L, 200L, 400L); // three minutes = two steps
        long start = Instant.parse("2026-12-19T00:00:00Z").toEpochMilli(); // a multiple of 2 minutes of session time
        assertEquals(new Now(100, State.REPLAY, OPENS), r.at(Instant.ofEpochMilli(start), 10));
        assertEquals(150, r.at(Instant.ofEpochMilli(start + 3_000), 10).price(), "half a minute of the session in 3 seconds");
        assertEquals(300, r.at(Instant.ofEpochMilli(start + 9_000), 10).price());
        assertEquals(100, r.at(Instant.ofEpochMilli(start + 12_000), 10).price(), "and again from the start");
    }

    @Test
    void withoutMinutesThePriceStandsStill() {
        assertEquals(2_572_855, nifty(CLOSES).at(CLOSES.plusSeconds(60), 10).price());
    }
}
