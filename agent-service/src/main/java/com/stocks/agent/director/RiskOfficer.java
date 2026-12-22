package com.stocks.agent.director;

import com.stocks.agent.core.Critic;
import com.stocks.agent.core.Run;
import com.stocks.agent.exchange.Exchange;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * The second agent of a director run. The planner's plan has already passed code's checks (ranges, timing, known
 * symbols); the risk officer looks for what code cannot judge: a plan that is legal but harmful or unrealistic for
 * the brief. It reads how each share has really moved lately, and compares the plan's sizes with that.
 *
 * It advises; people decide. After its last allowed objection the plan still goes to the learner, with the open
 * concerns shown next to the approve button.
 */
final class RiskOfficer {

    /** Times the risk officer may send a plan back; its review after that is final, and shown to the learner. */
    static final int MAX_OBJECTIONS = 2;

    private final Critic critic;
    private final Exchange exchange;
    private final String token;
    private final List<Exchange.Instrument> ours;
    private final Run run;

    RiskOfficer(Critic critic, Exchange exchange, String token, List<Exchange.Instrument> ours, Run run) {
        this.critic = critic;
        this.exchange = exchange;
        this.token = token;
        this.ours = ours;
        this.run = run;
    }

    Critic.Verdict review(String brief, Plan plan, int round, List<Directed.RiskReview> earlier) {
        run.log("note", round == 1 ? "The plan passed the code checks. The risk officer reviews it." : "The planner revised the plan. The risk officer reviews it again.", null);
        Critic.Verdict v = critic.review("risk", SYSTEM, task(brief, plan, round, earlier), 6, run, new Checks(exchange, token, ours));
        run.log("note", v.accepted() ? (v.answered() ? "The risk officer approves the plan." : "The risk officer gave no verdict, so it does not object.")
                : round > MAX_OBJECTIONS ? "The risk officer still has concerns. They go to you with the plan." : "The risk officer sends the plan back.", v.objections());
        return v;
    }

    /** What the risk officer can look at. Like the planner's tools, nothing here changes the market. */
    static final class Checks {
        private final Exchange exchange;
        private final String token;
        private final List<Exchange.Instrument> ours;

        Checks(Exchange exchange, String token, List<Exchange.Instrument> ours) {
            this.exchange = exchange;
            this.token = token;
            this.ours = ours;
        }

        @Tool(name = "markets", description = "Our shares: symbol, name, sector, price in rupees and current dials.")
        String markets() {
            return Planning.describe(exchange, token, ours);
        }

        @Tool(name = "recentMoves", description = """
                How one share really moved in the last 4 hours, from 1-minute bars: its biggest one-minute rise and
                fall, its typical one-minute move, and its whole range. Use it to judge whether a step is in proportion.""")
        String recentMoves(@ToolParam(description = "the symbol, for example TCS") String symbol) {
            if (ours.stream().noneMatch(i -> i.symbol().equals(symbol))) return symbol + " is not one of our shares.";
            return moves(symbol, exchange.candles(symbol, 60, 240));
        }
    }

    /** Pure, so it can be tested with made-up bars. */
    static String moves(String symbol, List<Exchange.Candle> bars) {
        if (bars.size() < 5) return "Not enough recent prices for " + symbol + " to judge.";
        double up = 0, down = 0, sum = 0, squares = 0;
        long high = Long.MIN_VALUE, low = Long.MAX_VALUE;
        for (int i = 1; i < bars.size(); i++) {
            double r = (double) bars.get(i).close() / bars.get(i - 1).close() - 1;
            up = Math.max(up, r);
            down = Math.min(down, r);
            sum += r;
            squares += r * r;
        }
        for (Exchange.Candle c : bars) {
            high = Math.max(high, c.high());
            low = Math.min(low, c.low());
        }
        int n = bars.size() - 1;
        double typical = Math.sqrt(Math.max(0, squares / n - (sum / n) * (sum / n)));
        return String.format(Locale.ROOT, "%s over the last %d minutes: biggest one-minute rise %+.2f%%, biggest fall %+.2f%%, typical one-minute move %.2f%%, "
                + "range %.2f to %.2f rupees (%.2f%% wide).", symbol, n, up * 100, down * 100, typical * 100, low / 100.0, high / 100.0, ((double) high / low - 1) * 100);
    }

    private static String task(String brief, Plan plan, int round, List<Directed.RiskReview> earlier) {
        String steps = plan.steps().stream().map(s -> String.format(Locale.ROOT, "- at %ds %s %s%s: %s", s.second(), s.action(),
                s.symbol() == null ? "" : s.symbol(), settings(s), s.says())).collect(Collectors.joining("\n"));
        String before = earlier.isEmpty() ? "" : "\n\nYour earlier reviews:\n" + earlier.stream()
                .map(r -> "Round " + r.round() + ": " + (r.approved() ? "approved" : "sent back: " + String.join(" ", r.concerns())))
                .collect(Collectors.joining("\n"));
        return "Review " + round + " of at most " + (MAX_OBJECTIONS + 1) + ". The learner asked for: " + brief
                + "\n\nThe plan \"" + plan.title() + "\":\n" + steps + "\nIt expects: " + plan.expectation() + before;
    }

    private static String settings(Plan.Step s) {
        StringBuilder b = new StringBuilder();
        add(b, "volatility", s.volatility());
        add(b, "trendPerMinute", s.trendPerMinute());
        add(b, "liquidity", s.liquidity());
        add(b, "spread", s.spread());
        add(b, "activity", s.activity());
        add(b, "percent", s.percent());
        add(b, "rate", s.rate());
        add(b, "fear", s.fear());
        return b.isEmpty() ? "" : " (" + b.substring(2) + ")";
    }

    private static void add(StringBuilder b, String name, Double v) {
        if (v != null) b.append(", ").append(name).append(' ').append(v);
    }

    private static final String SYSTEM = """
            You are the risk officer of a teaching exchange. A planner agent wrote a plan of timed changes to our
            shared markets for a learner's brief; code has already checked that every value is in range. Real people
            trade these shares, so you check what code cannot:
            - Proportion: compare each shock and trend with how the share really moved lately (recentMoves). A step
              many times the biggest recent move needs a brief that calls for a dramatic event.
            - Fit: every step serves the brief. No crashes or panics the learner did not ask for.
            - Pile-ups: several shares hit hard at once, or liquidity near its minimum together with a big crowd,
              turn a lesson into chaos.
            - Realism: central banks move rates by 0.25 to 0.5 points, 1 point is a shock; sectors react differently.

            Approve a plan that is proportionate and fits the brief; dramatic briefs deserve dramatic plans. Object
            only for concrete risks you checked, each naming the step and the fix ("Step 3: a -12% shock on TCS is 20
            times its biggest recent fall; -3% tells the same story"). In a later round, check that your earlier
            concerns were fixed. Write one plain sentence before each check, for a learner reading along. End with
            verdict.
            """;
}
