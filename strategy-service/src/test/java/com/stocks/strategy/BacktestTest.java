package com.stocks.strategy;

import com.stocks.engine.Side;
import com.stocks.strategy.Backtest.Result;
import com.stocks.strategy.Backtest.Round;
import com.stocks.strategy.Landscape.Kind;
import com.stocks.strategy.Rule.Breakout;
import com.stocks.strategy.Rule.Crossover;
import com.stocks.strategy.Rule.Dip;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BacktestTest {

    private static final long LAKH = 1_00_000_00L;

    /** A random walk, the same one for the same seed. */
    private static List<Bar> walk(long seed, int n) {
        Random random = new Random(seed);
        List<Bar> bars = new ArrayList<>();
        long price = 1_000_00;
        for (int i = 0; i < n; i++) {
            long open = price + random.nextInt(-500, 501);
            long close = open + random.nextInt(-2000, 2050);
            bars.add(new Bar(i * 86_400L, open, Math.max(open, close) + 300, Math.min(open, close) - 300, close));
            price = Math.max(10_000, close);
        }
        return bars;
    }

    private static Bar flat(int day, long open, long close) {
        return new Bar(day * 86_400L, open, Math.max(open, close), Math.min(open, close), close);
    }

    /**
     * THE test for a backtest: change the future, and the past must not move. Any peek ahead, anywhere in the code,
     * makes this fail.
     */
    @Test
    void theFutureCannotChangeThePast() {
        List<Bar> real = walk(1, 400);
        int today = 250;
        List<Bar> other = new ArrayList<>(real.subList(0, today));
        other.addAll(walk(99, 400).subList(today, 400));
        for (Rule rule : List.of(new Crossover(5, 20), new Dip(10, 1), new Breakout(10, 5))) {
            assertArrayEquals(Arrays.copyOf(Backtest.run(rule, real, LAKH).worth(), today),
                    Arrays.copyOf(Backtest.run(rule, other, LAKH).worth(), today), rule.toString());
        }
    }

    @Test
    void tradesAtTheNextOpenNotAtThePriceItDecidedOn() {
        List<Bar> bars = List.of(flat(0, 100_00, 100_00), flat(1, 100_00, 110_00), flat(2, 150_00, 150_00), flat(3, 150_00, 150_00));
        Round round = Backtest.run(new Crossover(1, 2), bars, LAKH).rounds().getFirst();
        assertEquals(2 * 86_400, round.boughtAt());
        assertTrue(round.buyPrice() > 150_00, "bought at " + round.buyPrice());
    }

    /** Every rupee is accounted for: what is left = budget + what all rounds earned. */
    @Test
    void roundsExplainTheResult() {
        List<Bar> bars = walk(7, 600);
        Result r = Backtest.run(new Breakout(10, 5), bars, LAKH);
        assertTrue(r.rounds().size() > 5);
        Round last = r.rounds().getLast();
        long earned = r.rounds().stream().filter(x -> x.gain() != null).mapToLong(Round::gain).sum();
        long cashAfterLastSale = LAKH + earned;
        if (last.soldAt() != null) {
            assertEquals(cashAfterLastSale, r.worth()[599]);
        } else {
            long paid = last.buyPrice() * last.shares();
            long expected = cashAfterLastSale - paid + last.shares() * bars.getLast().close();
            assertEquals(expected, r.worth()[599], paid * 0.002); // costs of the open round and a rounded average price
        }
    }

    @Test
    void bigOrdersGetWorsePrices() {
        long small = PaperMarket.trade(Side.BUY, 10, 1_000_00).price();
        long big = PaperMarket.trade(Side.BUY, 2_000, 1_000_00).price();
        assertTrue(1_000_00 < small && small < big, small + " " + big);
        assertTrue(PaperMarket.trade(Side.SELL, 2_000, 1_000_00).price() < 1_000_00);
    }

    @Test
    void worstFallIsMeasuredFromTheHighestPointBefore() {
        assertEquals(0.5, Backtest.worstFall(new long[]{100, 200, 150, 100, 300, 240}), 1e-9);
    }

    @Test
    void theLandscapeAgreesWithSingleBacktests() {
        List<Bar> bars = walk(3, 500);
        Landscape.View view = Landscape.of(Kind.CROSSOVER, bars, LAKH);
        int x = 4, y = 6; // 10 and 70
        assertEquals(Backtest.run(new Crossover(10, 70), bars, LAKH).gain(LAKH), view.gains()[x][y], 1e-12);
        assertNull(view.gains()[13][0], "28 is not shorter than 10");
        assertEquals(Backtest.run(new Crossover(10, 70), bars, LAKH).heldGain(LAKH), view.held(), 1e-12);
    }
}
