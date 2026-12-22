package com.stocks.agent.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What an evaluation measured. Every number is about the hidden 30% the agents never saw, because that is the only
 * place where skill and luck can be told apart.
 *
 * @param planned how many researches the evaluation will run in all
 */
public record Report(int planned, List<Item> items, List<Arm> arms, List<Pair> pairs) {

    public enum Setup { SOLO, SKEPTIC, SKEPTIC_MEMORY }

    /**
     * One research. excess = the rule's gain minus buying and holding. gap = how much better it looked on the data it
     * was chosen on than on the hidden data: the size of the overfitting.
     */
    public record Item(int task, String symbol, String period, Setup setup, String status, String chosen, Boolean heldUp,
                       Double seenExcess, Double unseenExcess, Double worst, Integer trips, int reviews, boolean changed,
                       long tokens, String error) {
        boolean done() {
            return "done".equals(status);
        }
    }

    /** One set-up over every task it finished. */
    public record Arm(Setup setup, int runs, int heldUp, double heldUpRate, double meanExcess, double meanGap, double meanTokens) {
    }

    /**
     * The same tasks with two set-ups, side by side. better/worse: tasks where `setup` beat `against` on the hidden
     * data, or lost. p: how likely a split at least this uneven is by chance alone (two-sided sign test).
     */
    public record Pair(Setup setup, Setup against, int better, int worse, int same, double p) {
    }

    static Report of(int planned, List<Item> items) {
        Map<Setup, List<Item>> by = items.stream().filter(Item::done).collect(Collectors.groupingBy(Item::setup));
        List<Arm> arms = new ArrayList<>();
        for (Setup s : Setup.values()) {
            List<Item> done = by.getOrDefault(s, List.of());
            if (done.isEmpty()) continue;
            int held = (int) done.stream().filter(i -> Boolean.TRUE.equals(i.heldUp())).count();
            arms.add(new Arm(s, done.size(), held, (double) held / done.size(), mean(done, Item::unseenExcess),
                    mean(done, i -> i.seenExcess() - i.unseenExcess()), done.stream().mapToLong(Item::tokens).average().orElse(0)));
        }
        List<Pair> pairs = new ArrayList<>();
        pair(items, Setup.SKEPTIC, Setup.SOLO, pairs);
        pair(items, Setup.SKEPTIC_MEMORY, Setup.SKEPTIC, pairs);
        pair(items, Setup.SKEPTIC_MEMORY, Setup.SOLO, pairs);
        return new Report(planned, List.copyOf(items), arms, pairs);
    }

    private static void pair(List<Item> items, Setup a, Setup b, List<Pair> out) {
        Map<Integer, Item> as = items.stream().filter(i -> i.done() && i.setup() == a).collect(Collectors.toMap(Item::task, i -> i));
        Map<Integer, Item> bs = items.stream().filter(i -> i.done() && i.setup() == b).collect(Collectors.toMap(Item::task, i -> i));
        int better = 0, worse = 0, same = 0;
        for (var e : as.entrySet()) {
            Item other = bs.get(e.getKey());
            if (other == null) continue;
            double d = e.getValue().unseenExcess() - other.unseenExcess();
            if (Math.abs(d) < 1e-4) same++; // the same rule chosen twice gives the same result
            else if (d > 0) better++;
            else worse++;
        }
        if (better + worse + same > 0) out.add(new Pair(a, b, better, worse, same, signTest(better, worse)));
    }

    /** Two-sided sign test: ties are left out, and each remaining task is a fair coin if the set-ups are equal. */
    static double signTest(int better, int worse) {
        int n = better + worse;
        if (n == 0) return 1;
        int k = Math.min(better, worse);
        double tail = 0, choose = 1; // C(n, 0)
        for (int i = 0; i <= k; i++) {
            tail += choose * Math.pow(0.5, n);
            choose = choose * (n - i) / (i + 1);
        }
        return Math.min(1, 2 * tail);
    }

    private static double mean(List<Item> items, Function<Item, Double> f) {
        return items.stream().mapToDouble(f::apply).average().orElse(0);
    }
}
