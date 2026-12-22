package com.stocks.agent.director;

import com.stocks.agent.director.Plan.Action;
import com.stocks.agent.director.Plan.Step;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PlanTest {

    static final Set<String> OURS = Set.of("TCS", "INFY", "RELIANCE", "HDFCBANK");

    static Step dials(int second, String symbol, double volatility) {
        return new Step(second, Action.DIALS, symbol, volatility, -0.5, null, 2.0, null, null, null, null, "Nerves spread.");
    }

    static Step shock(int second, String symbol, double percent) {
        return new Step(second, Action.SHOCK, symbol, null, null, null, null, null, percent, null, null, "News breaks.");
    }

    static Step economy(int second, Double rate, Double fear) {
        return new Step(second, Action.ECONOMY, null, null, null, null, null, null, null, rate, fear, "The RBI acts.");
    }

    @Test
    void aSensiblePlanPasses() {
        Plan plan = new Plan("Rate shock", List.of(economy(0, 0.075, 1.4), shock(5, "TCS", -3), dials(20, "TCS", 2)), "IT falls.");
        assertThat(plan.problems(OURS)).isEmpty();
        assertThat(plan.seconds()).isEqualTo(20);
    }

    @Test
    void everyMistakeIsNamedSoTheModelCanFixIt() {
        Plan plan = new Plan("", List.of(
                shock(30, "NIFTY50", 0),
                economy(10, 7.5, null),
                dials(300, "INFY", 9),
                new Step(400, null, "TCS", null, null, null, null, null, null, null, null, "")), " ");

        List<String> problems = plan.problems(OURS);

        assertThat(problems).contains(
                "Give the plan a title.",
                "Say in `expectation` what you expect the markets to do.",
                "Step 1: the first step must come within 10 seconds.",
                "Step 1: symbol must be one of HDFCBANK, INFY, RELIANCE, TCS.",
                "Step 1: percent must be between -20 and 20, and not 0.",
                "Step 2: steps must be in time order.",
                "Step 2: rate is a fraction: 0.075 means 7.5%.",
                "Step 3: second must be between 0 and 240.",
                "Step 3: volatility must be between 0.2 and 5.",
                "Step 4: action must be DIALS, SHOCK or ECONOMY.",
                "Step 4: `says` must be one sentence of at most 200 characters.");
    }

    @Test
    void tooLongOrEmptyPlansAreRefused() {
        List<Step> many = new ArrayList<>(Collections.nCopies(11, shock(0, "TCS", 1)));
        assertThat(new Plan("t", many, "e").problems(OURS)).contains("At most 10 steps, not 11.");
        assertThat(new Plan("t", List.of(), "e").problems(OURS)).contains("The plan has no steps.");
        assertThat(new Plan("t", List.of(economy(0, null, null)), "e").problems(OURS)).contains("Step 1: give rate, fear or both.");
    }

    @Test
    void eachStepIsMeasuredFromItsMomentToThirtySecondsLater() {
        Plan plan = new Plan("t", List.of(shock(0, "TCS", -5), economy(10, null, 2.0)), "e");
        Map<String, List<double[]>> prices = Map.of(
                "TCS", List.of(new double[]{0, 100}, new double[]{5, 96}, new double[]{30, 95}, new double[]{45, 94}),
                "INFY", List.of(new double[]{0, 50}, new double[]{5, 50}, new double[]{30, 51}, new double[]{45, 52}));

        List<Directed.Measured> m = Director.measure(plan, new double[]{0.4, 10.2}, 2, prices);

        assertThat(m).hasSize(3); // the shock on TCS, then the economy on both
        assertThat(m.get(0).symbol()).isEqualTo("TCS");
        assertThat(m.get(0).before()).isEqualTo(100);
        assertThat(m.get(0).after()).isEqualTo(95);
        assertThat(m.get(0).change()).isCloseTo(-0.05, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(m.get(1).symbol()).isEqualTo("INFY");
        assertThat(m.get(1).before()).isEqualTo(50);
        assertThat(m.get(1).after()).isEqualTo(51); // 10.2 s + 30 s = 40.2 s: the sample at 30 s, not the one at 45 s
    }
}
