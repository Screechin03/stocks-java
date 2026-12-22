package com.stocks.simulator;

import com.stocks.simulator.Ladder.Plan;
import com.stocks.simulator.Ladder.Quote;
import com.stocks.simulator.Ladder.Resting;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LadderTest {

    private static List<Quote> ladder(long fair) {
        return Ladder.around(fair, 250, 200_000, 300_000);
    }

    private static List<Resting> placed(List<Quote> quotes) {
        List<Resting> resting = new ArrayList<>();
        quotes.forEach(q -> resting.add(new Resting(resting.size(), q.side(), q.price(), q.quantity(), false)));
        return resting;
    }

    @Test
    void bidsAreAlwaysBelowAsks() {
        for (long fair = 249_000; fair < 251_000; fair += 7) {
            long bestBid = ladder(fair).stream().filter(q -> q.side().equals("BUY")).mapToLong(Quote::price).max().orElseThrow();
            long bestAsk = ladder(fair).stream().filter(q -> q.side().equals("SELL")).mapToLong(Quote::price).min().orElseThrow();
            assertTrue(bestBid <= fair && fair < bestAsk);
        }
    }

    @Test
    void whenNothingMovedThereIsNothingToDo() {
        Plan plan = Ladder.plan(ladder(250_100), placed(ladder(250_100)));
        assertEquals(new Plan(List.of(), List.of()), plan);
    }

    @Test
    void aSmallMoveOnlyTouchesTheEdges() {
        Plan plan = Ladder.plan(ladder(250_350), placed(ladder(250_100))); // one grid step up
        assertEquals(2, plan.cancel().size());
        assertEquals(2, plan.place().size());
    }

    @Test
    void nearlyUsedUpQuotesAreRefreshed() {
        Plan plan = Ladder.plan(List.of(new Quote("BUY", 250_000, 80)), List.of(new Resting(7, "BUY", 250_000, 10, false)));
        assertEquals(new Plan(List.of(7L), List.of(new Quote("BUY", 250_000, 80))), plan);
    }

    @Test
    void neverQuotesOutsideThePriceBand() {
        assertTrue(Ladder.around(299_900, 250, 200_000, 300_000).stream().allMatch(q -> q.price() <= 300_000));
    }

    @Test
    void moreLiquidityShowsMoreSharesAtTheSamePrices() {
        var normal = Ladder.around(250_000, 250, 200_000, 300_000, 1);
        var deep = Ladder.around(250_000, 250, 200_000, 300_000, 3);
        assertEquals(normal.stream().map(Ladder.Quote::price).toList(), deep.stream().map(Ladder.Quote::price).toList());
        for (int i = 0; i < normal.size(); i++) {
            assertEquals(normal.get(i).quantity() * 3, deep.get(i).quantity(), 1);
        }
    }

    @Test
    void lessLiquidityReplacesOrdersThatAreNowTooBig() {
        var normal = Ladder.around(250_000, 250, 200_000, 300_000, 1);
        var resting = new java.util.ArrayList<Ladder.Resting>();
        for (int i = 0; i < normal.size(); i++) {
            resting.add(new Ladder.Resting(i, normal.get(i).side(), normal.get(i).price(), normal.get(i).quantity(), false));
        }
        assertTrue(Ladder.plan(normal, resting).cancel().isEmpty(), "nothing to do while nothing changed");
        var thin = Ladder.plan(Ladder.around(250_000, 250, 200_000, 300_000, 0.3), resting);
        assertEquals(resting.size(), thin.cancel().size());
        assertEquals(resting.size(), thin.place().size());
    }
}
