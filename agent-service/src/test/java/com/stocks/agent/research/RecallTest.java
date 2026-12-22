package com.stocks.agent.research;

import com.stocks.agent.core.Run;
import com.stocks.agent.core.Scripted;
import com.stocks.agent.exchange.Exchange;
import com.stocks.agent.memory.Memory;
import com.stocks.agent.memory.MemoryTest;
import com.stocks.agent.memory.Words;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.vectorstore.SimpleVectorStore;

import java.time.Clock;
import java.time.Instant;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The researcher decides to look something up, and gets only what was knowable before its hidden period. */
class RecallTest {

    @Test
    void theResearcherLooksUpPastRunsWithoutSeeingAnythingFromItsHiddenPeriod() {
        Exchange exchange = mock(Exchange.class);
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(ResearchTest.overfitted());
        long hiddenFrom = 1_700_000_000L + 70 * 300L; // where the test data's hidden 30% starts
        SimpleVectorStore store = SimpleVectorStore.builder(new Words()).build();
        Memory memory = new Memory(() -> store);
        memory.remember(MemoryTest.finding("TCS", "Crossover 12 / 48", hiddenFrom - 50_000, hiddenFrom - 10_000, false), "Tata Consultancy Services", 0L);
        memory.remember(MemoryTest.finding("TCS", "Crossover 30 / 90", hiddenFrom - 5_000, hiddenFrom + 5_000, true), "Tata Consultancy Services", 0L);
        memory.remember(MemoryTest.finding("TCS", "Breakout 5 / 5", hiddenFrom + 1_000, hiddenFrom + 9_000, true), "Tata Consultancy Services", 0L);
        Scripted model = new Scripted()
                .calls("What did earlier research find?", "pastResearch", "{\"question\":\"crossover rules on TCS\"}")
                .calls("A crossover then.", "backtest", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50}")
                .calls("Done.", "submit", "{\"type\":\"CROSSOVER\",\"first\":10,\"second\":50,\"why\":\"Trend.\"}");
        Researcher researcher = new Researcher(null, exchange, null, null, memory, Clock.systemUTC());
        Run run = new Run("r", "me", Run.Kind.RESEARCH, Instant.EPOCH);
        var task = new Researcher.Task(new Exchange.Instrument("TCS", "Tata Consultancy Services", null), "ONE_MONTH", "beat holding", 4);

        Finding f = researcher.research(run, model, "token", task, new Researcher.Options(false, true));

        assertThat(f.chosen().rule()).isEqualTo("Crossover 10 / 50");
        String answer = ((ToolResponseMessage) model.prompts.get(1).getInstructions().getLast()).getResponses().getFirst().responseData();
        assertThat(answer).contains("Crossover 12 / 48").contains("did not hold up")              // old enough: verdict shown
                .contains("Crossover 30 / 90").contains("Its verdict is withheld")                // its verdict lies in our hidden part
                .doesNotContain("Breakout 5 / 5");                                                 // even its research does
        assertThat(model.prompts.getFirst().getInstructions().getFirst().getText()).contains("pastResearch");
        assertThat(run.since(0)).anyMatch(e -> e.type().equals("memory") && "researcher".equals(e.who()));
    }

    @Test
    void lookupsAreLimited() {
        Exchange exchange = mock(Exchange.class);
        when(exchange.backtest(anyString(), anyString(), anyString(), any(), anyLong())).thenReturn(ResearchTest.overfitted());
        Run run = new Run("r", "me", Run.Kind.RESEARCH, Instant.EPOCH);
        Desk desk = new Desk(exchange, "t", "TCS", "ONE_MONTH", 3, run);
        Recall recall = new Recall(new Memory(() -> SimpleVectorStore.builder(new Words()).build()), desk, run, "researcher", 1);

        assertThat(recall.pastResearch("anything")).startsWith("Nothing in memory yet");
        assertThat(recall.pastResearch("again")).startsWith("No lookups left");
        assertThat(desk.trials()).isEmpty(); // the probe that found the hidden start is nobody's try
    }
}
