package com.stocks.agent.research;

import com.stocks.agent.core.AgentLoop;
import com.stocks.agent.core.Critic;
import com.stocks.agent.core.Run;
import com.stocks.agent.core.Scripted;
import com.stocks.agent.exchange.Exchange;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.support.ToolCallbacks;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Two agents, one model script: the calls arrive in the order the agents take turns, as they would from Gemini. */
class SkepticTest {

    private final Exchange exchange = mock(Exchange.class);
    private final Run run = new Run("r", "me", Run.Kind.RESEARCH, Instant.EPOCH);

    private static String seen(Prompt prompt) {
        return prompt.getInstructions().stream()
                .map(m -> m instanceof ToolResponseMessage t ? t.getResponses().stream().map(ToolResponseMessage.ToolResponse::responseData).collect(Collectors.joining("\n")) : m.getText())
                .collect(Collectors.joining("\n"));
    }

    @Test
    void theSkepticObjectsTheResearcherAnswersWithEvidenceAndTheSkepticAccepts() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(ResearchTest.overfitted());
        Scripted model = new Scripted()
                // researcher
                .calls("A trend rule first.", "backtest", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50}")
                .calls("That is my rule.", "submit", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50,\"why\":\"Best gain.\"}")
                // skeptic, inside that submit
                .calls("Does it hold in both halves?", "halves", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50}")
                .calls("Is the setting fragile?", "backtest", "{\"type\":\"CROSSOVER\",\"first\":8,\"second\":40}")
                .calls("One rule tested, no alternatives.", "verdict", "{\"accept\":false,\"objections\":[\"Only one type was tested: try a DIP rule before choosing.\"]}")
                // researcher, answering
                .calls("Fair: a dip rule.", "backtest", "{\"type\":\"DIP\",\"first\":20,\"second\":2}")
                .calls("The crossover is still better.", "submit", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50,\"why\":\"It beat the dip rule and its neighbour.\"}")
                // skeptic, second review
                .calls("The objection was answered.", "verdict", "{\"accept\":true}");
        Skeptic skeptic = new Skeptic(new Critic(model, 8), run, "beat holding");
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 3, run, skeptic);
        skeptic.reviews(desk);

        AgentLoop.Outcome outcome = new AgentLoop(model, DefaultToolCallingManager.builder().build(), 20)
                .run("system", "goal", List.of(ToolCallbacks.from(desk)), desk::submitted, () -> false, AgentLoop.logTo(run, "researcher"));

        assertThat(outcome.done()).isTrue();
        assertThat(model.left()).isZero();
        assertThat(desk.reviews()).extracting(Finding.Review::accepted).containsExactly(false, true);
        assertThat(desk.trials()).extracting(Finding.Trial::by).containsExactly("researcher", "skeptic", "researcher");
        // The objection reached the researcher as the answer to its submit, with the extra tries.
        String researcherSaw = seen(model.prompts.get(5));
        assertThat(researcherSaw).contains("A skeptical reviewer objects").contains("try a DIP rule").contains("2 extra tries (4 left in all)");
        // The skeptic checked the halves and never saw the hidden part either.
        String skepticSaw = seen(model.prompts.get(4));
        assertThat(skepticSaw).contains("first half of the research period").contains("Review 1 of at most 3").doesNotContain("-15");
        assertThat(run.since(0)).filteredOn(e -> "skeptic".equals(e.who())).extracting(Run.Event::type).contains("thought", "tool", "result", "trial");

        Finding f = Researcher.judge("TCS", "ONE_MONTH", "beat holding", desk);
        assertThat(f.reviews()).hasSize(2);
        assertThat(f.verdict()).contains("tried 3 rules").contains("The skeptic accepted it too, and both were wrong");
    }

    @Test
    void afterTwoObjectionsTheThirdReviewIsFinalAndTheHiddenDataSaysWhoWasRight() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(ResearchTest.overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 3, run,
                (candidate, why, trials, round, earlier) -> new Critic.Verdict(false, List.of("Too few round trips."), true));
        desk.backtest("CROSSOVER", 10, 50);

        assertThat(desk.submit("CROSSOVER", 10, 50, "a")).startsWith("Not final yet").contains("Too few round trips");
        assertThat(desk.submit("CROSSOVER", 10, 50, "b")).startsWith("Not final yet").contains("6 left in all");
        assertThat(desk.submitted()).isFalse();
        assertThat(desk.submit("CROSSOVER", 10, 50, "c")).contains("the reviews are over");
        assertThat(desk.submitted()).isTrue();

        Finding f = Researcher.judge("TCS", "ONE_MONTH", "goal", desk);
        assertThat(f.reviews()).hasSize(3).allMatch(r -> !r.accepted());
        assertThat(f.verdict()).contains("The skeptic still objected, and the hidden data proved it right.");
    }

    @Test
    void aChangedChoiceIsReported() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(ResearchTest.overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 3, run,
                (candidate, why, trials, round, earlier) -> new Critic.Verdict(round > 1, round > 1 ? List.of() : List.of("Fragile."), true));
        desk.backtest("CROSSOVER", 10, 50);
        desk.backtest("BREAKOUT", 20, 10);
        desk.submit("CROSSOVER", 10, 50, "a");
        desk.submit("BREAKOUT", 20, 10, "b");

        assertThat(Researcher.judge("TCS", "ONE_MONTH", "goal", desk).verdict())
                .contains("changed its choice from Crossover 10 / 50 to Breakout 20 / 10");
    }

    @Test
    void theSkepticsBudgetIsItsOwnAndMemoryIsFree() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(ResearchTest.overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 1, run);
        desk.backtest("CROSSOVER", 10, 50);
        Skeptic.Checks checks = new Skeptic.Checks(desk);

        checks.backtest("CROSSOVER", 8, 40);
        checks.backtest("CROSSOVER", 12, 60);
        checks.backtest("CROSSOVER", 9, 45);
        assertThat(checks.backtest("CROSSOVER", 11, 55)).startsWith("No new tests left");
        assertThat(checks.backtest("CROSSOVER", 10, 50)).startsWith("Already tested");
        assertThat(desk.trials()).hasSize(4);
        assertThat(desk.backtest("DIP", 20, 2)).startsWith("No tries left"); // the researcher's 1 try is still spent
    }
}
