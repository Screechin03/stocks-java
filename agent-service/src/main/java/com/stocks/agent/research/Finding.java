package com.stocks.agent.research;

import java.util.List;

/**
 * What a research run found. "seen" is the 70% the agent could test on; "unseen" is the 30% kept from it, where
 * its final choice is judged by code. The gap between the two is the lesson.
 */
public record Finding(String symbol, String period, String goal, List<Trial> trials, Trial chosen, String why,
                      boolean agentChose, Slice seen, Slice unseen, boolean heldUp, String verdict, Curve curve,
                      List<Review> reviews) {

    /** One backtest, on the research period only. by: researcher or skeptic. Fractions: 0.05 = 5%. */
    public record Trial(int n, String rule, String type, double first, double second, double gain, double held,
                        double worst, int trips, String by) {
    }

    /** One time the skeptic looked at a submitted rule. answered = false: it gave no verdict, so it did not object. */
    public record Review(int round, String rule, String why, boolean accepted, List<String> objections, boolean answered) {
    }

    public record Slice(long from, long to, double gain, double held, double worst, int trips) {
    }

    /** The chosen rule over the whole history, at most 300 points, and where the hidden part starts. */
    public record Curve(long[] time, long[] worth, long[] held, long split) {
    }
}
