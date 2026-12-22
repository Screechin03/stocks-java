package com.stocks.agent.director;

import java.util.List;
import java.util.Map;

/**
 * Everything about a director run that the screen draws. `prices` grows while the plan runs: every 5 seconds, the
 * last price of each of our shares, as [seconds since start, rupees].
 */
public record Directed(String brief, Plan plan, Long startedAt, Map<String, List<double[]>> prices, List<Measured> measured,
                       String debrief, List<RiskReview> reviews) {

    /** One look by the risk officer at a plan that passed the code checks. */
    public record RiskReview(int round, String title, boolean approved, List<String> concerns, boolean answered) {
    }

    /** Concerns the risk officer still had when the plan went to the learner. Empty: it approved. */
    public List<String> openConcerns() {
        return reviews == null || reviews.isEmpty() || reviews.getLast().approved() ? List.of() : reviews.getLast().concerns();
    }

    /** What one step did to one market: the price when it happened and 30 seconds later (or when the run ended). */
    public record Measured(int step, String symbol, double before, double after, double change, String says) {
    }

    Directed with(Long startedAt, Map<String, List<double[]>> prices, List<Measured> measured, String debrief) {
        return new Directed(brief, plan, startedAt, prices, measured, debrief, reviews);
    }
}
