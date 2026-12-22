package com.stocks.agent.memory;

import com.stocks.agent.research.Finding;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SimpleVectorStore;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class MemoryTest {

    /** A finished run whose research period ends at seenTo and hidden period at unseenTo (epoch seconds). */
    public static Finding finding(String symbol, String rule, long seenTo, long unseenTo, boolean heldUp) {
        var t = new Finding.Trial(1, rule, "CROSSOVER", 10, 50, 0.08, 0.04, 0.06, 9, "researcher");
        return new Finding(symbol, "ONE_YEAR", "beat holding", List.of(t), t, "It rides trends.", true,
                new Finding.Slice(seenTo - 1000, seenTo, 0.08, 0.04, 0.06, 9),
                new Finding.Slice(seenTo, unseenTo, heldUp ? 0.05 : -0.0731, 0.012, 0.07, 4), heldUp, "verdict", null,
                List.of(new Finding.Review(1, rule, "why", false, List.of("Almost all the gain came in the first half."), true)));
    }

    @Test
    void recallIsPointInTimeSoTheHiddenPeriodNeverLeaks() {
        SimpleVectorStore store = SimpleVectorStore.builder(new Words()).build();
        Memory memory = new Memory(() -> store);
        long hiddenFrom = 2_000_000;
        memory.remember(finding("TCS", "Crossover 10 / 50", 1_000_000, 1_500_000, true), "Tata Consultancy Services", 1L);   // all of it before
        memory.remember(finding("TCS", "Crossover 20 / 100", 1_800_000, 2_100_000, false), "Tata Consultancy Services", 2L); // its verdict is in our hidden part
        memory.remember(finding("TCS", "Breakout 20 / 10", 2_050_000, 2_300_000, false), "Tata Consultancy Services", 3L);   // even its research is

        List<Memory.Recalled> found = memory.recall("trend rules on TCS", hiddenFrom, 10);

        assertThat(found).hasSize(2).noneMatch(r -> r.facts().contains("Breakout 20 / 10"));
        Memory.Recalled old = found.stream().filter(r -> r.facts().contains("Crossover 10 / 50")).findFirst().orElseThrow();
        Memory.Recalled recent = found.stream().filter(r -> r.facts().contains("Crossover 20 / 100")).findFirst().orElseThrow();
        assertThat(old.verdictShown()).isTrue();
        assertThat(old.heldUp()).isTrue();
        assertThat(recent.verdictShown()).isFalse();
        assertThat(recent.heldUp()).isNull();
        assertThat(recent.unseenGain()).isNull();
        // The text itself never carries hidden-period numbers: they live in metadata, behind the rule.
        assertThat(found).allSatisfy(r -> assertThat(r.facts()).doesNotContain("-7.31").doesNotContain("7.31"));
    }

    @Test
    void theDocumentSaysWhatWasTestedChosenAndObjected() {
        String text = Memory.text(finding("INFY", "Crossover 10 / 50", 1, 2, true), "Infosys");
        assertThat(text).startsWith("Research on INFY (Infosys), hourly bars over a year.")
                .contains("Crossover 10 / 50, tested by the researcher: rule +8.00%, holding +4.00%, worst fall 6.00%, 9 round trips")
                .contains("Chosen: Crossover 10 / 50. Reasons: It rides trends.")
                .contains("the skeptic objected: Almost all the gain came in the first half.")
                .doesNotContain("beat holding"); // other learners' goals are their own
    }

    @Test
    void similarRunsComeFirst() {
        SimpleVectorStore store = SimpleVectorStore.builder(new Words()).build();
        Memory memory = new Memory(() -> store);
        memory.remember(finding("TCS", "Crossover 10 / 50", 10, 20, true), "Tata Consultancy Services", 1L);
        memory.remember(finding("RELIANCE", "Dip 2.0% below the 20-bar average", 10, 20, true), "Reliance Industries", 2L);

        assertThat(memory.recall("Reliance Industries dip below average", 100, 1)).singleElement()
                .satisfies(r -> assertThat(r.symbol()).isEqualTo("RELIANCE"));
    }

    @Test
    void withoutAnEmbeddingModelMemoryIsOffAndSaysSo() {
        Memory off = new Memory(() -> null);
        assertThat(off.on()).isFalse();
        assertThatThrownBy(() -> off.recall("x", 1, 1)).isInstanceOf(Memory.Off.class).hasMessageContaining("Gemini key");
        Memory broken = new Memory(() -> { throw new IllegalStateException("Cassandra is down"); });
        assertThat(broken.on()).isFalse();
    }
}
