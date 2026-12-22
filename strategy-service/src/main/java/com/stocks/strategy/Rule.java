package com.stocks.strategy;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.stocks.strategy.Strategy.Wish;

import java.util.Arrays;

/**
 * What a user can configure. Rules are DATA, not code. Running code that strangers typed in is a research project of its
 * own (sandboxing, endless loops, stolen secrets); three numbers in a JSON object can do no harm.
 *
 * "sealed" = these are all the rules there are, so a switch over them is checked by the compiler.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = Rule.Crossover.class, name = "CROSSOVER"),
        @JsonSubTypes.Type(value = Rule.Dip.class, name = "DIP"),
        @JsonSubTypes.Type(value = Rule.Breakout.class, name = "BREAKOUT")
})
@JsonIgnoreProperties("barsNeeded")
public sealed interface Rule {

    int MAX_BARS = 200;

    /** A fresh strategy without any memory. A Rule can be shared; a Strategy belongs to one run. */
    Strategy start();

    /** How many bars it must see before it can have an opinion. */
    int barsNeeded();

    /** @throws BadRule with a message for the user */
    void check();

    class BadRule extends RuntimeException {
        public BadRule(String message) {
            super(message);
        }
    }

    private static void between(String what, double n, double min, double max) {
        if (!(n >= min && n <= max)) { // also true for NaN
            throw new BadRule(what + " must be between " + (long) min + " and " + (long) max);
        }
    }

    /** Follow the trend: own shares while the average of the last few bars is above the average of many bars. */
    record Crossover(int fast, int slow) implements Rule {

        @Override
        public Strategy start() {
            Average quick = new Average(fast);
            Average calm = new Average(slow);
            return bar -> {
                quick.add(bar.close());
                calm.add(bar.close());
                return !calm.isFull() ? Wish.KEEP : quick.value() > calm.value() ? Wish.SHARES : Wish.CASH;
            };
        }

        @Override
        public int barsNeeded() {
            return slow;
        }

        @Override
        public void check() {
            between("the short average", fast, 1, MAX_BARS);
            between("the long average", slow, 2, MAX_BARS);
            if (fast >= slow) throw new BadRule("the short average must be shorter than the long one");
        }
    }

    /** Bet on a return to normal: buy when the price is `percent` below its average, sell when it is back there. */
    record Dip(int average, double percent) implements Rule {

        @Override
        public Strategy start() {
            Average normal = new Average(average);
            return bar -> {
                normal.add(bar.close());
                if (!normal.isFull()) return Wish.KEEP;
                if (bar.close() <= normal.value() * (1 - percent / 100)) return Wish.SHARES;
                return bar.close() >= normal.value() ? Wish.CASH : Wish.KEEP; // on the way back: be patient
            };
        }

        @Override
        public int barsNeeded() {
            return average;
        }

        @Override
        public void check() {
            between("the average", average, 2, MAX_BARS);
            if (!(percent >= 0.1 && percent <= 50)) throw new BadRule("the dip must be between 0.1% and 50%");
        }
    }

    /** Bet on momentum: buy when the price is higher than in all of the last `high` bars, sell below the last `low`. */
    record Breakout(int high, int low) implements Rule {

        @Override
        public Strategy start() {
            long[] highs = new long[high];
            long[] lows = new long[low];
            int[] seen = {0};
            return bar -> {
                Wish wish = Wish.KEEP;
                if (seen[0] >= barsNeeded() - 1) { // compare with the bars BEFORE this one, or nothing is ever higher
                    if (bar.close() > Arrays.stream(highs).max().orElseThrow()) wish = Wish.SHARES;
                    else if (bar.close() < Arrays.stream(lows).min().orElseThrow()) wish = Wish.CASH;
                }
                highs[seen[0] % high] = bar.high();
                lows[seen[0] % low] = bar.low();
                seen[0]++;
                return wish;
            };
        }

        @Override
        public int barsNeeded() {
            return Math.max(high, low) + 1;
        }

        @Override
        public void check() {
            between("the bars for buying", high, 1, MAX_BARS);
            between("the bars for selling", low, 1, MAX_BARS);
        }
    }
}
