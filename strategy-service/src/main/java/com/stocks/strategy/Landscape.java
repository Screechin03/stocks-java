package com.stocks.strategy;

import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.IntStream;

/**
 * The result of EVERY setting of a rule, side by side. It answers the question a single backtest can't: is my setting
 * good, or lucky? A wide hill means the idea works whatever the exact numbers are. A lonely tower between holes means
 * the numbers were fitted to the past ("overfitting"), and the future will look different.
 */
public final class Landscape {

    public enum Kind {
        CROSSOVER(steps(2, 2), steps(10, 10), (x, y) -> new Rule.Crossover(x.intValue(), y.intValue())),
        DIP(steps(5, 5), steps(0.5, 0.5), (x, y) -> new Rule.Dip(x.intValue(), y)),
        BREAKOUT(steps(5, 5), steps(5, 5), (x, y) -> new Rule.Breakout(x.intValue(), y.intValue()));

        final double[] xs;
        final double[] ys;
        final BiFunction<Double, Double, Rule> rule;

        Kind(double[] xs, double[] ys, BiFunction<Double, Double, Rule> rule) {
            this.xs = xs;
            this.ys = ys;
            this.rule = rule;
        }

        private static double[] steps(double from, double by) {
            return IntStream.range(0, 14).mapToDouble(i -> from + i * by).toArray();
        }
    }

    /** @param gains [x][y], as fractions; null where the two numbers make no sense together */
    public record View(double[] xs, double[] ys, Double[][] gains, double held) {
    }

    private Landscape() {
    }

    /** 196 backtests that share nothing, so all processor cores can work on them at once. */
    public static View of(Kind kind, List<Bar> bars, long budget) {
        Double[][] gains = new Double[kind.xs.length][kind.ys.length];
        IntStream.range(0, kind.xs.length * kind.ys.length).parallel().forEach(i -> {
            int x = i / kind.ys.length;
            int y = i % kind.ys.length;
            Rule rule = kind.rule.apply(kind.xs[x], kind.ys[y]);
            try {
                rule.check();
            } catch (Rule.BadRule impossible) {
                return;
            }
            gains[x][y] = Backtest.run(rule, bars, budget).gain(budget); // every task writes its own cell: no lock needed
        });
        return new View(kind.xs, kind.ys, gains, Backtest.change(budget, Backtest.hold(bars, budget)[bars.size() - 1]));
    }
}
