package com.stocks.agent.director;

import com.stocks.agent.core.AgentLoop;
import com.stocks.agent.core.Critic;
import com.stocks.agent.core.Run;
import com.stocks.agent.core.Scripted;
import com.stocks.agent.exchange.Exchange;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.support.ToolCallbacks;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RiskOfficerTest {

    private final Exchange exchange = mock(Exchange.class);
    private final List<Exchange.Instrument> ours = List.of(new Exchange.Instrument("TCS", "Tata Consultancy Services", null),
            new Exchange.Instrument("HDFCBANK", "HDFC Bank", null));
    private final Run run = new Run("r", "me", Run.Kind.DIRECTOR, Instant.EPOCH);

    /** Bars that move 0.1% a minute, with one 0.5% fall. */
    private static List<Exchange.Candle> calm() {
        List<Exchange.Candle> bars = new ArrayList<>();
        long price = 3_600_00;
        for (int i = 0; i < 60; i++) {
            price = i == 30 ? price * 995 / 1000 : i % 2 == 0 ? price * 1001 / 1000 : price * 999 / 1000;
            bars.add(new Exchange.Candle(1_700_000_000L + i * 60L, price, price + 50, price - 50, price, 10));
        }
        return bars;
    }

    private static final String HUGE_SHOCK = """
            {"plan":{"title":"IT panic","expectation":"TCS falls hard.","steps":[
              {"second":0,"action":"SHOCK","symbol":"TCS","percent":-15,"says":"TCS crashes."}]}}""";
    private static final String SMALL_SHOCK = """
            {"plan":{"title":"IT panic","expectation":"TCS falls.","steps":[
              {"second":0,"action":"SHOCK","symbol":"TCS","percent":-2,"says":"TCS falls on weak orders."}]}}""";

    @Test
    void recentMovesAreMeasuredFromRealBars() {
        String said = RiskOfficer.moves("TCS", calm());
        assertThat(said).contains("last 59 minutes").contains("biggest fall -0.50%").contains("biggest one-minute rise +0.10%");
        assertThat(RiskOfficer.moves("TCS", calm().subList(0, 3))).startsWith("Not enough");
    }

    @Test
    void theRiskOfficerSendsBackADisproportionateStepAndThePlannerFixesIt() {
        when(exchange.dials(anyString(), anyString())).thenAnswer(i -> new Exchange.Settings(i.getArgument(1), 3_600_00, false, Exchange.Dials.NORMAL));
        when(exchange.candles(eq("TCS"), eq(60), anyInt())).thenReturn(calm());
        Scripted model = new Scripted()
                .calls("Look first.", "markets", "{}")
                .calls("A crash in TCS.", "propose", HUGE_SHOCK)
                // risk officer, inside that propose
                .calls("How much does TCS usually move?", "recentMoves", "{\"symbol\":\"TCS\"}")
                .calls("-15% is 30 times its biggest recent fall.", "verdict",
                        "{\"accept\":false,\"objections\":[\"Step 1: -15% is 30 times TCS's biggest recent fall; -2% tells the same story.\"]}")
                // planner, fixing
                .calls("Smaller shock.", "propose", SMALL_SHOCK)
                // risk officer, second review
                .calls("Now in proportion.", "verdict", "{\"accept\":true}");
        RiskOfficer officer = new RiskOfficer(new Critic(model, 6), exchange, "t", ours, run);
        Planning planning = new Planning(exchange, "t", ours, run, "Panic in IT shares", officer);

        AgentLoop.Outcome outcome = new AgentLoop(model, DefaultToolCallingManager.builder().build(), 12)
                .run("s", "t", List.of(ToolCallbacks.from(planning)), planning::done, () -> false, AgentLoop.logTo(run, "planner"));

        assertThat(outcome.done()).isTrue();
        assertThat(model.left()).isZero();
        assertThat(planning.accepted().steps().getFirst().percent()).isEqualTo(-2.0);
        assertThat(planning.reviews()).extracting(Directed.RiskReview::approved).containsExactly(false, true);
        List<String> plannerAnswers = run.since(0).stream().filter(e -> "planner".equals(e.who()) && e.type().equals("result")).map(Run.Event::text).toList();
        assertThat(plannerAnswers.get(1)).contains("The risk officer sends it back").contains("30 times");
        assertThat(plannerAnswers.get(2)).contains("Accepted by the checks and the risk officer");
        String officerSaw = model.prompts.get(3).getInstructions().stream()
                .map(m -> m instanceof ToolResponseMessage t ? t.getResponses().getFirst().responseData() : m.getText()).collect(Collectors.joining("\n"));
        assertThat(officerSaw).contains("Panic in IT shares").contains("percent -15.0").contains("biggest fall -0.50%");
        assertThat(run.since(0)).filteredOn(e -> "risk".equals(e.who())).extracting(Run.Event::type).contains("thought", "tool", "result");
    }

    @Test
    void codeChecksComeFirstSoTheRiskOfficerNeverSeesABrokenPlan() {
        Scripted model = new Scripted();
        RiskOfficer officer = new RiskOfficer(new Critic(model, 6), exchange, "t", ours, run);
        Planning planning = new Planning(exchange, "t", ours, run, "brief", officer);

        String said = planning.propose(new Plan("x", List.of(new Plan.Step(0, Plan.Action.SHOCK, "NOPE", null, null, null, null, null, 2.0, null, null, "s")), "e"));

        assertThat(said).contains("symbol must be one of");
        assertThat(model.prompts).isEmpty();
        assertThat(planning.reviews()).isEmpty();
    }

    @Test
    void afterTheLastObjectionThePlanGoesToThePersonWithTheConcerns() {
        Scripted model = new Scripted();
        for (int i = 0; i < 3; i++) model.calls("Still too big.", "verdict", "{\"accept\":false,\"objections\":[\"Step 1 is too big.\"]}");
        RiskOfficer officer = new RiskOfficer(new Critic(model, 6), exchange, "t", ours, run);
        Planning planning = new Planning(exchange, "t", ours, run, "brief", officer);
        Plan plan = new Plan("x", List.of(new Plan.Step(0, Plan.Action.SHOCK, "TCS", null, null, null, null, null, -9.0, null, null, "s")), "e");

        assertThat(planning.propose(plan)).contains("sends it back");
        assertThat(planning.propose(plan)).contains("sends it back");
        assertThat(planning.propose(plan)).contains("goes to the learner with them");

        assertThat(planning.done()).isTrue();
        Directed d = new Directed("brief", planning.accepted(), null, java.util.Map.of(), List.of(), null, planning.reviews());
        assertThat(d.openConcerns()).containsExactly("Step 1 is too big.");
    }
}
