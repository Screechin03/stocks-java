package com.stocks.agent.research;

import com.stocks.agent.core.AgentLoop;
import com.stocks.agent.core.Run;
import com.stocks.agent.core.Scripted;
import com.stocks.agent.exchange.Exchange;
import com.stocks.agent.exchange.Exchange.Backtest;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.support.ToolCallbacks;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchTest {

    /**
     * 100 bars. The rule climbs 20% in the first 70 (with one 10% dip), then loses 15% in the last 30 while holding
     * stays flat: a rule that fits the past and fails the future, the most common story in trading research.
     */
    static Backtest overfitted() {
        int n = 100;
        long[] time = new long[n], price = new long[n], worth = new long[n], held = new long[n];
        for (int i = 0; i < n; i++) {
            time[i] = 1_700_000_000L + i * 300L;
            price[i] = 100_00;
            held[i] = 1_00_000_00;
            worth[i] = i < 70 ? 1_00_000_00 + i * 28_571 : 1_20_000_00 - (i - 69) * 60_000; // +20% by bar 70, then -15%
        }
        worth[30] = worth[29] * 9 / 10; // the dip: 10% below the high before it
        List<Exchange.Round> rounds = List.of(new Exchange.Round(time[5], 100_00, 10, time[20], 101_00L, 10_00L),
                new Exchange.Round(time[40], 100_00, 10, time[60], 102_00L, 20_00L),
                new Exchange.Round(time[80], 100_00, 10, null, null, null));
        return new Backtest(new Exchange.Course(time, price, worth, held), rounds, 0.02, 0, 0.3, 500,
                List.of(new Exchange.Part(time[0], time[70], 0.20, 0.0), new Exchange.Part(time[70], time[99], -0.15, 0.0)));
    }

    private final Exchange exchange = mock(Exchange.class);
    private final Run run = new Run("r", "me", Run.Kind.RESEARCH, Instant.EPOCH);

    @Test
    void theAgentOnlyEverSeesTheResearchPeriod() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 5, run);

        String said = desk.backtest("crossover", 10, 50);

        assertThat(said).contains("+20.00%").contains("10.00%").contains("2 round trips").contains("Tries left: 4");
        assertThat(said).doesNotContain("-15").doesNotContain("15.00");
    }

    @Test
    void aWrongRuleCostsNoTryAndNoBacktest() {
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 5, run);

        assertThat(desk.backtest("CROSSOVER", 50, 10)).startsWith("Not tested, and no try used").contains("shorter");
        assertThat(desk.backtest("MOON", 1, 2)).contains("CROSSOVER, DIP or BREAKOUT");
        assertThat(desk.backtest("DIP", 20, 80)).contains("between 0.1 and 50");
        assertThat(desk.backtest("BREAKOUT", 2.5, 3)).contains("whole number");
        verify(exchange, never()).backtest(anyString(), anyString(), anyString(), any(), anyLong());
        assertThat(desk.trials()).isEmpty();
    }

    @Test
    void triesRunOutAndRepeatsAreFree() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 2, run);

        desk.backtest("CROSSOVER", 10, 50);
        assertThat(desk.backtest("CROSSOVER", 10, 50)).startsWith("Already tested");
        desk.backtest("DIP", 20, 2);
        assertThat(desk.backtest("BREAKOUT", 20, 10)).startsWith("No tries left");
        verify(exchange, times(2)).backtest(anyString(), anyString(), anyString(), any(), anyLong());
        verify(exchange).backtest(eq("token"), eq("TCS"), eq("ONE_MONTH"), eq(Map.of("type", "DIP", "average", 20, "percent", 2.0)), eq(Desk.BUDGET));
    }

    @Test
    void onlyATestedRuleCanBeSubmitted() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 5, run);

        assertThat(desk.submit("CROSSOVER", 10, 50, "trend")).contains("test Crossover 10 / 50 with backtest first");
        desk.backtest("CROSSOVER", 10, 50);
        assertThat(desk.submit("CROSSOVER", 10, 50, "It follows the trend.")).startsWith("Submitted");
        assertThat(desk.submitted()).isTrue();
    }

    @Test
    void codeJudgesTheChoiceOnTheUnseenPartAndSaysSoHonestly() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 5, run);
        desk.backtest("CROSSOVER", 10, 50);
        desk.backtest("DIP", 20, 2);
        desk.submit("CROSSOVER", 10, 50, "It follows the trend.");

        Finding f = Researcher.judge("TCS", "ONE_MONTH", "beat holding", desk);

        assertThat(f.heldUp()).isFalse();
        assertThat(f.seen().gain()).isEqualTo(0.20);
        assertThat(f.unseen().gain()).isEqualTo(-0.15);
        assertThat(f.unseen().worst()).isGreaterThan(0.12);
        assertThat(f.unseen().trips()).isEqualTo(1);
        assertThat(f.verdict()).startsWith("Did not hold up").contains("-15.0%").contains("tried 2 rules");
        assertThat(f.curve().split()).isEqualTo(1_700_000_000L + 70 * 300L);
        assertThat(f.why()).isEqualTo("It follows the trend.");
    }

    @Test
    void withoutAChoiceTheBestTestedRuleIsJudgedAndThatIsSaid() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 5, run);
        desk.backtest("BREAKOUT", 20, 10);

        Finding f = Researcher.judge("TCS", "ONE_MONTH", "goal", desk);

        assertThat(f.agentChose()).isFalse();
        assertThat(f.chosen().rule()).isEqualTo("Breakout 20 / 10");
        assertThat(f.verdict()).contains("ran out of turns");
    }

    /** The whole loop with Spring AI running the real tools: the model's arguments arrive as JSON, like from Gemini. */
    @Test
    void theAgentResearchesThroughRealToolCalls() {
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(overfitted());
        Desk desk = new Desk(exchange, "token", "TCS", "ONE_MONTH", 4, run);
        Scripted model = new Scripted()
                .calls("Start with a trend rule.", "backtest", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50}")
                .calls("Now a mean reversion rule.", "backtest", "{\"type\":\"DIP\",\"first\":20,\"second\":1.5}")
                .calls("The crossover did best.", "submit", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50,\"why\":\"It rides trends.\"}");

        AgentLoop.Outcome outcome = new AgentLoop(model, DefaultToolCallingManager.builder().build(), 10)
                .run("system", "goal", List.of(ToolCallbacks.from(desk)), desk::submitted, () -> false, AgentLoop.logTo(run, "researcher"));

        assertThat(outcome.done()).isTrue();
        assertThat(desk.trials()).extracting(Finding.Trial::rule).containsExactly("Crossover 10 / 50", "Dip 1.5% below the 20-bar average");
        assertThat(run.since(0)).extracting(Run.Event::type).contains("thought", "tool", "result", "trial");
        String everythingTheModelSaw = model.prompts.getLast().getInstructions().stream()
                .map(m -> m instanceof ToolResponseMessage t ? t.getResponses().stream().map(ToolResponseMessage.ToolResponse::responseData).collect(Collectors.joining("\n")) : m.getText())
                .collect(Collectors.joining("\n"));
        assertThat(everythingTheModelSaw).contains("+20.00%").doesNotContain("-15");
    }
}
