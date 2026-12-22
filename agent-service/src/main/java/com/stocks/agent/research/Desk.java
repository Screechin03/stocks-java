package com.stocks.agent.research;

import com.stocks.agent.core.Critic;
import com.stocks.agent.core.Run;
import com.stocks.agent.exchange.Exchange;
import com.stocks.agent.exchange.Exchange.Backtest;
import com.stocks.agent.research.Finding.Slice;
import com.stocks.agent.research.Finding.Trial;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The research agent's two tools, for one run. `backtest` only ever reports the research period: the model never
 * sees the last 30% of the prices, so it cannot fit its choice to them, however hard it tries. That is the same
 * discipline as a held-out test set in machine learning, enforced by code instead of by good intentions.
 */
final class Desk {

    static final long BUDGET = 1_00_000_00; // ₹1,00,000

    private final Exchange exchange;
    private final String token;
    private final String symbol;
    private final String period;
    private final Run run;
    private final List<Trial> trials = new ArrayList<>();
    private final Map<String, Backtest> tested = new HashMap<>();
    private final List<Finding.Review> reviews = new ArrayList<>();
    private final Reviewer reviewer;
    private int tries;
    private volatile Trial chosen;
    private volatile String why;
    private volatile RuntimeException broken;
    private Backtest probe;

    /** Looks at a submitted rule before it is final. Null: every submission is final. */
    interface Reviewer {
        Critic.Verdict review(Trial candidate, String why, List<Trial> trials, int round, List<Finding.Review> earlier);
    }

    /** The skeptic may object this many times; its review after the last answer is final either way. */
    static final int MAX_OBJECTIONS = 2;
    /** Each objection gives the researcher this many extra tries to answer it with evidence. */
    static final int EXTRA_TRIES = 2;

    Desk(Exchange exchange, String token, String symbol, String period, int tries, Run run) {
        this(exchange, token, symbol, period, tries, run, null);
    }

    Desk(Exchange exchange, String token, String symbol, String period, int tries, Run run, Reviewer reviewer) {
        this.exchange = exchange;
        this.token = token;
        this.symbol = symbol;
        this.period = period;
        this.tries = tries;
        this.run = run;
        this.reviewer = reviewer;
    }

    @Tool(name = "backtest", description = """
            Test one rule on the research period and get its result: gain of the rule, gain of buying and holding,
            worst fall from a high, and round trips. Costs are included. Each call uses one of your tries.""")
    synchronized String backtest(@ToolParam(description = "CROSSOVER, DIP or BREAKOUT") String type,
                    @ToolParam(description = "first number of the rule") double first,
                    @ToolParam(description = "second number of the rule") double second) {
        if (used("researcher") >= tries) return "No tries left. Call submit with the best rule you tested.";
        String said = test(type, first, second, "researcher");
        if (said.startsWith("Already")) return said + " Try something else.";
        return said.startsWith("Not tested") ? said : said + " Tries left: " + (tries - used("researcher")) + ".";
    }

    /**
     * Runs one backtest for either agent, and reports the research period only. A rule already tested is answered
     * from memory, whoever tested it. The caller counts tries.
     */
    synchronized String test(String type, double first, double second, String by) {
        Map<String, Object> rule;
        try {
            rule = Rules.of(type, first, second);
        } catch (IllegalArgumentException e) {
            return "Not tested, and no try used: " + e.getMessage() + ".";
        }
        String name = Rules.name(rule);
        if (tested.containsKey(name)) return "Already tested: " + describe(find(name));
        Backtest b;
        try {
            b = exchange.backtest(token, symbol, period, rule, BUDGET);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 401) throw e; // the login expired: nothing the agent can fix, so stop
            return "Not tested, and no try used: the exchange answered " + e.getStatusCode().value() + ". " + detail(e);
        }
        tested.put(name, b);
        Slice seen = seen(b);
        Trial t = new Trial(trials.size() + 1, name, (String) rule.get("type"), first, second, seen.gain(), seen.held(), seen.worst(), seen.trips(), by);
        trials.add(t);
        run.log(by, "trial", name, t);
        return describe(t);
    }

    /** @return what a tested rule did, or null if nobody has tested it. Never runs a backtest. */
    synchronized String recall(String type, double first, double second) {
        try {
            String name = Rules.name(Rules.of(type, first, second));
            return tested.containsKey(name) ? "Already tested: " + describe(find(name)) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The research period cut in two: does the rule work in both halves, or did one lucky stretch carry it? */
    synchronized String halves(String type, double first, double second) {
        String name;
        try {
            name = Rules.name(Rules.of(type, first, second));
        } catch (IllegalArgumentException e) {
            return "No such rule: " + e.getMessage() + ".";
        }
        Backtest b = tested.get(name);
        if (b == null) return name + " has not been tested yet. Test it first.";
        int split = split(b);
        Slice a = fromCurve(b, 0, split / 2);
        Slice z = fromCurve(b, split / 2, split);
        return String.format(Locale.ROOT, "%s, first half of the research period: rule %+.2f%%, holding %+.2f%%, worst fall %.2f%%, %d round trips. "
                        + "Second half: rule %+.2f%%, holding %+.2f%%, worst fall %.2f%%, %d round trips.", name,
                a.gain() * 100, a.held() * 100, a.worst() * 100, a.trips(), z.gain() * 100, z.held() * 100, z.worst() * 100, z.trips());
    }

    /**
     * Where the hidden 30% starts, in epoch seconds: the line memory must not cross. Known from any backtest; before
     * the first one, a probe backtest is run only to read the bar times, and nobody sees its result.
     */
    synchronized long hiddenFrom() {
        Backtest any = tested.isEmpty() ? probe() : tested.values().iterator().next();
        return any.course().time()[split(any)];
    }

    private Backtest probe() {
        if (probe == null) probe = exchange.backtest(token, symbol, period, Rules.of("CROSSOVER", 10, 50), BUDGET);
        return probe;
    }

    private int used(String by) {
        return (int) trials.stream().filter(t -> t.by().equals(by)).count();
    }

    @Tool(name = "submit", description = """
            Choose your final rule. It must be one you tested. It will then be judged on the 30% of history you
            never saw. Call this exactly once, at the end.""")
    synchronized String submit(@ToolParam(description = "CROSSOVER, DIP or BREAKOUT") String type,
                  @ToolParam(description = "first number of the rule") double first,
                  @ToolParam(description = "second number of the rule") double second,
                  @ToolParam(description = "why this rule, in at most three plain sentences for a learner") String why) {
        String name;
        try {
            name = Rules.name(Rules.of(type, first, second));
        } catch (IllegalArgumentException e) {
            return "Not accepted: " + e.getMessage() + ".";
        }
        if (!tested.containsKey(name)) return "Not accepted: test " + name + " with backtest first.";
        Trial candidate = find(name);
        String reasons = why == null ? "" : why.strip();
        if (reviewer == null) return choose(candidate, reasons);
        int round = reviews.size() + 1;
        Critic.Verdict v;
        try {
            v = reviewer.review(candidate, reasons, List.copyOf(trials), round, List.copyOf(reviews));
        } catch (RuntimeException e) {
            broken = e; // the run fails with this; the researcher is told to stop
            return "The review could not run. Stop here.";
        }
        reviews.add(new Finding.Review(round, name, reasons, v.accepted(), v.objections(), v.answered()));
        if (v.accepted()) return choose(candidate, reasons);
        if (round > MAX_OBJECTIONS) {
            choose(candidate, reasons);
            return "The skeptic still objects, but the reviews are over: your rule goes to the unseen 30% as it is. Stop here.";
        }
        tries += EXTRA_TRIES;
        return "Not final yet. A skeptical reviewer objects:\n- " + String.join("\n- ", v.objections())
                + "\nAnswer with evidence: you have " + EXTRA_TRIES + " extra tries (" + (tries - used("researcher")) + " left in all). "
                + "Then submit again: the same rule if the evidence still supports it, or a better one, with a why that answers each objection.";
    }

    private String choose(Trial candidate, String reasons) {
        this.chosen = candidate;
        this.why = reasons;
        return "Submitted. It is being judged on the unseen 30% now. Stop here.";
    }

    private static String detail(RestClientResponseException e) {
        String body = e.getResponseBodyAsString();
        int at = body.indexOf("\"detail\":\"");
        return at < 0 ? "" : body.substring(at + 10, Math.max(at + 10, body.indexOf('"', at + 10)));
    }

    /** The researcher is finished: a final choice, or a review that broke. */
    boolean submitted() {
        return chosen != null || broken != null;
    }

    RuntimeException broken() {
        return broken;
    }

    List<Finding.Review> reviews() {
        return List.copyOf(reviews);
    }

    List<Trial> trials() {
        return List.copyOf(trials);
    }

    Trial chosen() {
        return chosen;
    }

    String why() {
        return why;
    }

    Backtest result(Trial t) {
        return tested.get(t.rule());
    }

    private Trial find(String name) {
        return trials.stream().filter(t -> t.rule().equals(name)).findFirst().orElseThrow();
    }

    private static String describe(Trial t) {
        return String.format(Locale.ROOT, "%s in the research period: rule %+.2f%%, buying and holding %+.2f%%, worst fall %.2f%%, %d round trips.",
                t.rule(), t.gain() * 100, t.held() * 100, t.worst() * 100, t.trips());
    }

    /** Same split as strategy-service: the first 70% of the bars. */
    static int split(Backtest b) {
        return b.course().time().length * 7 / 10;
    }

    static Slice seen(Backtest b) {
        int split = split(b);
        return slice(b, 0, split, b.parts().get(0).gain(), b.parts().get(0).heldGain());
    }

    static Slice unseen(Backtest b) {
        int split = split(b);
        return slice(b, split, b.course().time().length - 1, b.parts().get(1).gain(), b.parts().get(1).heldGain());
    }

    /** A slice whose gains come from the curves themselves, for cuts strategy-service does not report. */
    static Slice fromCurve(Backtest b, int from, int to) {
        long[] w = b.course().worth(), h = b.course().held();
        return slice(b, from, to, (double) w[to] / w[from] - 1, (double) h[to] / h[from] - 1);
    }

    private static Slice slice(Backtest b, int from, int to, double gain, double held) {
        long[] time = b.course().time();
        long[] worth = b.course().worth();
        long peak = worth[from];
        double worst = 0;
        for (int i = from; i <= to; i++) {
            peak = Math.max(peak, worth[i]);
            worst = Math.max(worst, 1 - (double) worth[i] / peak);
        }
        long start = time[from];
        long end = time[to];
        int trips = (int) b.rounds().stream().filter(r -> r.boughtAt() >= start && r.boughtAt() < end).count();
        return new Slice(start, end, gain, held, worst, trips);
    }
}
