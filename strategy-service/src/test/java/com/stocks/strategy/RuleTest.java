package com.stocks.strategy;

import com.stocks.strategy.Rule.BadRule;
import com.stocks.strategy.Rule.Breakout;
import com.stocks.strategy.Rule.Crossover;
import com.stocks.strategy.Rule.Dip;
import com.stocks.strategy.Strategy.Wish;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.stream.LongStream;

import static com.stocks.strategy.Strategy.Wish.CASH;
import static com.stocks.strategy.Strategy.Wish.KEEP;
import static com.stocks.strategy.Strategy.Wish.SHARES;
import static org.junit.jupiter.api.Assertions.*;

class RuleTest {

    private static List<Wish> wishes(Rule rule, long... closes) {
        Strategy s = rule.start();
        return LongStream.of(closes).mapToObj(c -> s.onClose(new Bar(0, c, c, c, c))).toList();
    }

    @Test
    void crossoverFollowsTheTrendOnceItHasSeenEnough() {
        assertEquals(List.of(KEEP, KEEP, SHARES, SHARES, CASH), wishes(new Crossover(1, 3), 100, 110, 120, 130, 90));
    }

    @Test
    void dipBuysLowWaitsAndSellsAtTheAverage() {
        // average of 3 after each bar: -, -, 1000, 963, 927, 957
        assertEquals(List.of(KEEP, KEEP, CASH, SHARES, KEEP, CASH), wishes(new Dip(3, 5), 1000, 1000, 1000, 890, 900, 1080));
    }

    @Test
    void breakoutComparesWithEarlierBarsOnly() {
        assertEquals(List.of(KEEP, KEEP, SHARES, KEEP, CASH), wishes(new Breakout(2, 2), 100, 101, 102, 102, 99));
    }

    @Test
    void everyRunStartsWithoutMemory() {
        Rule rule = new Crossover(1, 2);
        assertEquals(wishes(rule, 1, 2, 3), wishes(rule, 1, 2, 3));
        assertEquals(KEEP, wishes(rule, 5).getFirst());
    }

    @Test
    void impossibleNumbersAreRefused() {
        assertThrows(BadRule.class, () -> new Crossover(20, 10).check());
        assertThrows(BadRule.class, () -> new Dip(10, Double.NaN).check());
        assertThrows(BadRule.class, () -> new Breakout(0, 5).check());
        assertThrows(BadRule.class, () -> new Crossover(10, 1_000_000_000).check()); // would need 8 GB
    }

    @Test
    void survivesTheTripThroughJson() {
        JsonMapper json = JsonMapper.builder().build();
        for (Rule rule : List.of(new Crossover(5, 20), new Dip(10, 2.5), new Breakout(20, 10))) {
            String text = json.writerFor(Rule.class).writeValueAsString(rule);
            assertEquals(rule, json.readValue(text, Rule.class), text);
        }
    }
}
