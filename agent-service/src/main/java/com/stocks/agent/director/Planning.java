package com.stocks.agent.director;

import com.stocks.agent.core.Critic;
import com.stocks.agent.core.Run;
import com.stocks.agent.exchange.Exchange;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** The director's tools while it plans: two to look, one to propose. Nothing here changes the market. */
final class Planning {

    static final Map<String, String> SECTORS = Map.of("TCS", "IT", "INFY", "IT", "HDFCBANK", "Banks", "RELIANCE", "Energy");
    /** Code's checks and the risk officer's reviews together; enough for two code fixes and every risk round. */
    static final int MAX_PROPOSALS = 3 + RiskOfficer.MAX_OBJECTIONS + 1;

    private final Exchange exchange;
    private final String token;
    private final List<Exchange.Instrument> ours;
    private final Run run;
    private final String brief;
    private final RiskOfficer officer;
    private final List<Directed.RiskReview> reviews = new ArrayList<>();
    private int proposals;
    private volatile Plan accepted;
    private volatile RuntimeException broken;

    Planning(Exchange exchange, String token, List<Exchange.Instrument> ours, Run run) {
        this(exchange, token, ours, run, "", null);
    }

    /** @param officer reviews every plan that passes code's checks; null = no review */
    Planning(Exchange exchange, String token, List<Exchange.Instrument> ours, Run run, String brief, RiskOfficer officer) {
        this.exchange = exchange;
        this.token = token;
        this.ours = ours;
        this.run = run;
        this.brief = brief;
        this.officer = officer;
    }

    @Tool(name = "markets", description = "The shares you may steer: symbol, name, sector, price in rupees and current dials.")
    String markets() {
        return describe(exchange, token, ours);
    }

    static String describe(Exchange exchange, String token, List<Exchange.Instrument> ours) {
        return ours.stream().map(i -> {
            var s = exchange.dials(token, i.symbol());
            var d = s.dials();
            return String.format(Locale.ROOT, "%s (%s), sector %s, price %.2f, dials: volatility %.1f, trendPerMinute %.1f, liquidity %.1f, spread %.1f, activity %.1f",
                    i.symbol(), i.name(), SECTORS.getOrDefault(i.symbol(), "Other"), s.target() / 100.0,
                    d.volatility(), d.trendPerMinute(), d.liquidity(), d.spread(), d.activity());
        }).collect(Collectors.joining("\n"));
    }

    @Tool(name = "economy", description = "The economy now: interest rate as a fraction, and fear (1 = usual option volatility).")
    String economy() {
        var e = exchange.economy(token);
        return String.format(Locale.ROOT, "rate %.4f (%.2f%%), fear %.2f", e.rate(), e.rate() * 100, e.fear());
    }

    @Tool(name = "propose", description = "Submit the plan for checking. Returns either 'Accepted' or the problems to fix.")
    synchronized String propose(@ToolParam(description = "the whole plan") Plan plan) {
        if (++proposals > MAX_PROPOSALS) return "No more proposals: the plan could not be fixed in " + MAX_PROPOSALS + " tries.";
        Set<String> symbols = ours.stream().map(Exchange.Instrument::symbol).collect(Collectors.toSet());
        List<String> problems = plan == null ? List.of("Send a plan.") : plan.problems(symbols);
        if (!problems.isEmpty()) {
            run.log("note", "The plan was sent back with " + problems.size() + (problems.size() == 1 ? " problem." : " problems."), problems);
            return "Not accepted. Fix these and call propose again:\n- " + String.join("\n- ", problems);
        }
        if (officer == null) {
            accepted = plan;
            return "Accepted. It goes to the learner for approval now. Stop here.";
        }
        // Code found nothing wrong; now the second agent looks for what code cannot judge.
        int round = reviews.size() + 1;
        Critic.Verdict v;
        try {
            v = officer.review(brief, plan, round, List.copyOf(reviews));
        } catch (RuntimeException e) {
            broken = e;
            return "The review could not run. Stop here.";
        }
        reviews.add(new Directed.RiskReview(round, plan.title(), v.accepted(), v.objections(), v.answered()));
        if (v.accepted() || round > RiskOfficer.MAX_OBJECTIONS) {
            accepted = plan;
            return v.accepted() ? "Accepted by the checks and the risk officer. It goes to the learner for approval now. Stop here."
                    : "The risk officer still has concerns, but the reviews are over: the plan goes to the learner with them. Stop here.";
        }
        return "Not accepted. The risk officer sends it back:\n- " + String.join("\n- ", v.objections())
                + "\nFix each concern, keep what was fine, and call propose again.";
    }

    Plan accepted() {
        return accepted;
    }

    List<Directed.RiskReview> reviews() {
        return List.copyOf(reviews);
    }

    RuntimeException broken() {
        return broken;
    }

    boolean done() {
        return accepted != null || broken != null || proposals >= MAX_PROPOSALS;
    }
}
