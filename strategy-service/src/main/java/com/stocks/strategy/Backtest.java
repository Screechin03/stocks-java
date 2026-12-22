package com.stocks.strategy;

import com.stocks.engine.Side;
import com.stocks.strategy.PaperMarket.Fill;
import com.stocks.strategy.Strategy.Wish;

import java.util.ArrayList;
import java.util.List;

/** Runs a rule over past prices as if we had been there. Pure computing: same input, same result, no Spring. */
public final class Backtest {

    /**
     * @param worth    cash plus shares after every bar, in paise
     * @param held     the same for somebody who bought at the start and did nothing. The bar every rule has to clear.
     * @param worst    the deepest fall from a high point, as a fraction. 0.2 = at some moment 20% of the money was gone.
     */
    public record Result(long[] worth, long[] held, List<Round> rounds, double worst, long costs) {

        public double gain(long budget) {
            return change(budget, worth[worth.length - 1]);
        }

        public double heldGain(long budget) {
            return change(budget, held[held.length - 1]);
        }
    }

    /** Bought and sold again. soldAt is null while the shares are still there. */
    public record Round(long boughtAt, long buyPrice, long shares, Long soldAt, Long sellPrice, Long gain) {
    }

    private Backtest() {
    }

    public static Result run(Rule rule, List<Bar> bars, long budget) {
        Strategy strategy = rule.start();
        long[] worth = new long[bars.size()];
        List<Round> rounds = new ArrayList<>();
        long cash = budget;
        long shares = 0;
        long costs = 0;
        long cashBefore = 0;
        Wish wish = Wish.KEEP;

        for (int i = 0; i < worth.length; i++) {
            Bar bar = bars.get(i);

            // 1. Yesterday's decision is carried out at today's FIRST price. Deciding on a closing price and also
            //    buying at that same price would be trading on information we didn't have yet.
            if (wish == Wish.SHARES && shares == 0) {
                long want = Sizing.affordable(cash, bar.open());
                if (want > 0) {
                    Fill f = PaperMarket.trade(Side.BUY, want, bar.open());
                    cashBefore = cash;
                    cash -= f.value() + f.costs();
                    costs += f.costs();
                    shares = f.shares();
                    rounds.add(new Round(bar.time(), f.price(), shares, null, null, null));
                }
            } else if (wish == Wish.CASH && shares > 0) {
                Fill f = PaperMarket.trade(Side.SELL, shares, bar.open());
                cash += f.value() - f.costs();
                costs += f.costs();
                shares -= f.shares();
                if (shares == 0) {
                    Round r = rounds.removeLast();
                    rounds.add(new Round(r.boughtAt(), r.buyPrice(), r.shares(), bar.time(), f.price(), cash - cashBefore));
                }
            }
            worth[i] = cash + shares * bar.close();

            // 2. Only now does the strategy see this bar.
            wish = strategy.onClose(bar);
        }
        return new Result(worth, hold(bars, budget), rounds, worstFall(worth), costs);
    }

    /** Somebody who buys at the very first price and then does nothing. */
    static long[] hold(List<Bar> bars, long budget) {
        long first = bars.getFirst().open();
        long want = Sizing.affordable(budget, first);
        long shares = 0;
        long cash = budget;
        if (want > 0) {
            Fill f = PaperMarket.trade(Side.BUY, want, first);
            shares = f.shares();
            cash -= f.value() + f.costs();
        }
        long[] worth = new long[bars.size()];
        for (int i = 0; i < worth.length; i++) worth[i] = cash + shares * bars.get(i).close();
        return worth;
    }

    static double worstFall(long[] worth) {
        long top = 0;
        double worst = 0;
        for (long w : worth) {
            top = Math.max(top, w);
            worst = Math.max(worst, 1 - (double) w / top);
        }
        return worst;
    }

    static double change(long from, long to) {
        return (double) to / from - 1;
    }
}
