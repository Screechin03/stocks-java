package com.stocks.agent.research;

import com.stocks.agent.core.Critic;
import com.stocks.agent.core.Run;
import com.stocks.agent.memory.Memory;
import com.stocks.agent.research.Finding.Trial;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * The second agent of a research run: a skeptical senior quant who reviews the researcher's choice before it is
 * judged. It sees the same research period as the researcher and nothing more (the hidden 30% stays hidden from
 * both), but it has a check the researcher never used: the two halves of the research period.
 *
 * Whether the skeptic helps is measured, not assumed: the verdict on hidden data says afterwards who was right.
 */
final class Skeptic implements Desk.Reviewer {

    /** Backtests the skeptic may run in one review, on top of answers from memory. */
    static final int CHECKS = 3;

    private final Critic critic;
    private final Run run;
    private final String goal;
    private final Memory memory;
    private Desk desk;

    Skeptic(Critic critic, Run run, String goal) {
        this(critic, run, goal, null);
    }

    /** @param memory past research it may look up once per review; null = none */
    Skeptic(Critic critic, Run run, String goal, Memory memory) {
        this.critic = critic;
        this.run = run;
        this.goal = goal;
        this.memory = memory;
    }

    /** The desk is built with the skeptic as its reviewer, so it is handed over afterwards. */
    void reviews(Desk desk) {
        this.desk = desk;
    }

    @Override
    public Critic.Verdict review(Trial candidate, String why, List<Trial> trials, int round, List<Finding.Review> earlier) {
        run.log("note", round == 1 ? "The researcher chose " + candidate.rule() + ". The skeptic reviews it."
                : "The researcher answered and submitted " + candidate.rule() + ". The skeptic reviews it again.", null);
        Checks checks = new Checks(desk);
        String task = task(candidate, why, trials, round, earlier);
        Critic.Verdict v = memory == null
                ? critic.review("skeptic", SYSTEM, task, CHECKS + 4, run, checks)
                : critic.review("skeptic", SYSTEM, task + "\n\nYou may look up one earlier research run with pastResearch, for example to see whether a similar choice held up before.",
                        CHECKS + 5, run, checks, new Recall(memory, desk, run, "skeptic", 1));
        run.log("note", v.accepted() ? (v.answered() ? "The skeptic accepts " + candidate.rule() + "." : "The skeptic gave no verdict, so it does not object.")
                : "The skeptic objects" + (round > Desk.MAX_OBJECTIONS ? ", but the reviews are over." : ". The researcher must answer."), v.objections());
        return v;
    }

    /** The skeptic's own tools for one review. */
    static final class Checks {
        private final Desk desk;
        private int used;

        Checks(Desk desk) {
            this.desk = desk;
        }

        @Tool(name = "backtest", description = """
                Test a rule yourself on the research period, for example a neighbour of the chosen setting. Rules
                already tested are answered from memory for free. You have 3 new tests per review.""")
        synchronized String backtest(@ToolParam(description = "CROSSOVER, DIP or BREAKOUT") String type,
                                     @ToolParam(description = "first number of the rule") double first,
                                     @ToolParam(description = "second number of the rule") double second) {
            if (used >= CHECKS) {
                String known = desk.recall(type, first, second);
                return known != null ? known : "No new tests left in this review. Give your verdict.";
            }
            String said = desk.test(type, first, second, "skeptic");
            if (!said.startsWith("Not tested") && !said.startsWith("Already")) used++;
            return said;
        }

        @Tool(name = "halves", description = """
                The research period cut in two halves, for a rule that was tested: does it work in both, or did one
                lucky stretch carry it? Free.""")
        String halves(@ToolParam(description = "CROSSOVER, DIP or BREAKOUT") String type,
                      @ToolParam(description = "first number of the rule") double first,
                      @ToolParam(description = "second number of the rule") double second) {
            return desk.halves(type, first, second);
        }
    }

    private String task(Trial c, String why, List<Trial> trials, int round, List<Finding.Review> earlier) {
        String table = trials.stream().map(t -> String.format(Locale.ROOT, "%d. %s (by the %s): rule %+.2f%%, holding %+.2f%%, worst fall %.2f%%, %d round trips",
                t.n(), t.rule(), t.by(), t.gain() * 100, t.held() * 100, t.worst() * 100, t.trips())).collect(Collectors.joining("\n"));
        String before = earlier.isEmpty() ? "" : "\n\nYour earlier reviews:\n" + earlier.stream()
                .map(r -> "Round " + r.round() + ", " + r.rule() + ": " + (r.accepted() ? "accepted" : "objected: " + String.join(" ", r.objections())))
                .collect(Collectors.joining("\n"));
        return String.format(Locale.ROOT, """
                Review %d of at most %d. The goal: %s

                The researcher chose %s: rule %+.2f%%, holding %+.2f%%, worst fall %.2f%%, %d round trips.
                Its reasons: %s

                Everything tested so far, research period only:
                %s%s""", round, Desk.MAX_OBJECTIONS + 1, goal, c.rule(), c.gain() * 100, c.held() * 100, c.worst() * 100, c.trips(),
                why.isBlank() ? "(none given)" : why, table, before);
    }

    private static final String SYSTEM = """
            You are a skeptical senior quant reviewing a junior researcher's trading rule before it is tested on
            prices neither of you has seen. Your job is to catch overfitting: a rule that fits the past by luck.

            Check what matters, with your tools, before judging:
            - Fragility: test one or two neighbours of the chosen setting (for example 8 / 40 next to 10 / 50). If
              they do much worse, the choice is probably luck.
            - Stability: call halves. A rule that made all its gain in one half is fragile.
            - Too few trades: fewer than 5 round trips is too little evidence.
            - The goal: does it meet it, including the limit on the worst fall?

            Be fair. Accept a rule when the evidence is reasonable; real rules are never perfect, and objecting to
            everything teaches nothing. Object only for concrete reasons you checked, each one saying what to test or
            change. In a later round, judge whether the researcher answered your earlier objections with evidence.
            Write one or two plain sentences before each check, for a learner reading along. End with verdict.
            """;
}
