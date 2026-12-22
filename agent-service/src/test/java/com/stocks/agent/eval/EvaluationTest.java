package com.stocks.agent.eval;

import com.stocks.agent.core.Brain;
import com.stocks.agent.core.Run;
import com.stocks.agent.core.Runs;
import com.stocks.agent.eval.Report.Setup;
import com.stocks.agent.exchange.Exchange;
import com.stocks.agent.research.Finding;
import com.stocks.agent.research.Researcher;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EvaluationTest {

    /** Runs the work at once, on the caller's thread. */
    static final class Inline extends AbstractExecutorService {
        public void shutdown() { }
        public List<Runnable> shutdownNow() { return List.of(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return false; }
        public boolean awaitTermination(long t, TimeUnit u) { return true; }
        public void execute(Runnable r) { r.run(); }
    }

    private static Finding finding(String rule, double seenExcess, double unseenExcess) {
        var t = new Finding.Trial(1, rule, "CROSSOVER", 10, 50, seenExcess, 0, 0.05, 8, "researcher");
        return new Finding("TCS", "ONE_YEAR", "g", List.of(t), t, "", true, new Finding.Slice(0, 1, seenExcess, 0, 0.05, 8),
                new Finding.Slice(1, 2, unseenExcess, 0, 0.06, 3), unseenExcess > 0, "v", null, List.of());
    }

    @Test
    void theSignTestIsExact() {
        assertThat(Report.signTest(8, 2)).isCloseTo(0.109375, within(1e-9)); // 2 * (1 + 10 + 45) / 1024
        assertThat(Report.signTest(5, 5)).isEqualTo(1.0);
        assertThat(Report.signTest(0, 0)).isEqualTo(1.0);
        assertThat(Report.signTest(10, 0)).isCloseTo(2 / 1024.0, within(1e-12));
    }

    @Test
    void everySetUpRunsEveryTaskInRotatingOrderAndTheReportComparesThem() {
        Researcher researcher = mock(Researcher.class);
        Brain brain = mock(Brain.class);
        when(brain.get()).thenReturn(mock(ChatModel.class));
        List<String> order = new ArrayList<>();
        for (String s : List.of("TCS", "INFY")) {
            when(researcher.check(eq(new Researcher.Request(s, "ONE_YEAR", null, 6))))
                    .thenReturn(new Researcher.Task(new Exchange.Instrument(s, s, null), "ONE_YEAR", "g", 6));
        }
        when(researcher.research(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            Researcher.Task task = inv.getArgument(3);
            Researcher.Options o = inv.getArgument(4);
            order.add(task.market().symbol() + (o.skeptic() ? "+skeptic" : ""));
            // The skeptic helps on TCS, changes nothing on INFY.
            return o.skeptic() && task.market().symbol().equals("TCS") ? finding("Dip", 0.04, 0.02) : finding("Crossover", 0.09, -0.03);
        });
        Evaluation evaluation = new Evaluation(brain, researcher, new Runs(Clock.systemUTC()), new Inline(), Clock.systemUTC());

        Run run = evaluation.start("me", "token", new Evaluation.Request(List.of("TCS", "INFY"), List.of("ONE_YEAR"), List.of(Setup.SOLO, Setup.SKEPTIC), 6));

        assertThat(run.stage()).isEqualTo(Run.Stage.DONE);
        assertThat(order).containsExactly("TCS", "TCS+skeptic", "INFY+skeptic", "INFY"); // who goes first rotates
        Report r = (Report) run.result();
        assertThat(r.items()).hasSize(4).allMatch(i -> i.status().equals("done"));
        Report.Arm solo = r.arms().stream().filter(a -> a.setup() == Setup.SOLO).findFirst().orElseThrow();
        Report.Arm skeptic = r.arms().stream().filter(a -> a.setup() == Setup.SKEPTIC).findFirst().orElseThrow();
        assertThat(solo.heldUpRate()).isZero();
        assertThat(skeptic.heldUpRate()).isEqualTo(0.5);
        assertThat(solo.meanGap()).isCloseTo(0.12, within(1e-9)); // looked 9% better than holding, was 3% worse
        assertThat(r.pairs()).singleElement().satisfies(p -> {
            assertThat(p.setup()).isEqualTo(Setup.SKEPTIC);
            assertThat(p.better()).isEqualTo(1);
            assertThat(p.same()).isEqualTo(1);
            assertThat(p.p()).isEqualTo(1.0); // one task proves nothing, and the report says so
        });
    }

    @Test
    void tooBigAnEvaluationIsRefusedBeforeAnyModelCall() {
        Researcher researcher = mock(Researcher.class);
        when(researcher.check(any())).thenAnswer(inv -> new Researcher.Task(new Exchange.Instrument("X", "X", null), "ONE_YEAR", "g", 6));
        Evaluation evaluation = new Evaluation(mock(Brain.class), researcher, new Runs(Clock.systemUTC()), new Inline(), Clock.systemUTC());

        assertThatThrownBy(() -> evaluation.start("me", "t", new Evaluation.Request(List.of("A", "B", "C", "D", "E"), List.of("ONE_MONTH", "ONE_YEAR"),
                List.of(Setup.SOLO, Setup.SKEPTIC, Setup.SKEPTIC_MEMORY), 6))).hasMessageContaining("at most 24");
    }
}
