package com.stocks.agent.director;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the director proposes: a timed list of changes. It is data, checked here line by line before a person ever
 * sees it, and carried out by code. The model never touches the market itself.
 */
public record Plan(String title, List<Step> steps, String expectation) {

    public enum Action { DIALS, SHOCK, ECONOMY }

    /**
     * @param second when, counted from the start of the run
     * @param says   one sentence for the learner, like a news ticker
     */
    public record Step(int second, Action action, String symbol, Double volatility, Double trendPerMinute,
                       Double liquidity, Double spread, Double activity, Double percent, Double rate, Double fear,
                       String says) {
    }

    static final int MAX_STEPS = 10;
    static final int MAX_SECOND = 240;

    /** @return what is wrong, in sentences the model can fix. Empty = fine. */
    public List<String> problems(Set<String> ours) {
        List<String> p = new ArrayList<>();
        if (title == null || title.isBlank()) p.add("Give the plan a title.");
        if (expectation == null || expectation.isBlank()) p.add("Say in `expectation` what you expect the markets to do.");
        if (steps == null || steps.isEmpty()) {
            p.add("The plan has no steps.");
            return p;
        }
        if (steps.size() > MAX_STEPS) p.add("At most " + MAX_STEPS + " steps, not " + steps.size() + ".");
        int before = -1;
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            String at = "Step " + (i + 1) + ": ";
            if (s.second() < 0 || s.second() > MAX_SECOND) p.add(at + "second must be between 0 and " + MAX_SECOND + ".");
            if (s.second() < before) p.add(at + "steps must be in time order.");
            before = s.second();
            if (i == 0 && s.second() > 10) p.add(at + "the first step must come within 10 seconds.");
            if (s.says() == null || s.says().isBlank() || s.says().length() > 200) p.add(at + "`says` must be one sentence of at most 200 characters.");
            if (s.action() == null) {
                p.add(at + "action must be DIALS, SHOCK or ECONOMY.");
                continue;
            }
            switch (s.action()) {
                case DIALS -> {
                    market(p, at, s.symbol(), ours);
                    range(p, at, "volatility", s.volatility(), 0.2, 5);
                    range(p, at, "trendPerMinute", s.trendPerMinute(), -2, 2);
                    range(p, at, "liquidity", s.liquidity(), 0.2, 5);
                    range(p, at, "spread", s.spread(), 1, 10);
                    range(p, at, "activity", s.activity(), 0, 5);
                }
                case SHOCK -> {
                    market(p, at, s.symbol(), ours);
                    if (s.percent() == null || !(Math.abs(s.percent()) >= 0.1 && Math.abs(s.percent()) <= 20))
                        p.add(at + "percent must be between -20 and 20, and not 0.");
                }
                case ECONOMY -> {
                    if (s.rate() == null && s.fear() == null) p.add(at + "give rate, fear or both.");
                    if (s.rate() != null && s.rate() > 0.2 && s.rate() <= 20) p.add(at + "rate is a fraction: 0.075 means 7.5%.");
                    else range(p, at, "rate", s.rate(), 0, 0.2);
                    range(p, at, "fear", s.fear(), 0.5, 3);
                }
            }
        }
        return p;
    }

    public int seconds() {
        return steps.getLast().second();
    }

    private static void market(List<String> p, String at, String symbol, Set<String> ours) {
        if (symbol == null || !ours.contains(symbol)) p.add(at + "symbol must be one of " + String.join(", ", ours.stream().sorted().toList()) + ".");
    }

    private static void range(List<String> p, String at, String name, Double v, double min, double max) {
        if (v != null && !(v >= min && v <= max)) p.add(String.format(Locale.ROOT, "%s%s must be between %s and %s.", at, name, num(min), num(max)));
    }

    private static String num(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
