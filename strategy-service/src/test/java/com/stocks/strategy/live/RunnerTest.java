package com.stocks.strategy.live;

import com.stocks.engine.Side;
import com.stocks.strategy.Bar;
import com.stocks.strategy.Rule.Crossover;
import com.stocks.strategy.live.Exchange.Filled;
import com.stocks.strategy.live.Exchange.Refused;
import com.stocks.strategy.live.LiveStrategy.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** The real database (its constraints are part of the design) and a pretend exchange that can fail on command. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration({FlywayAutoConfiguration.class, JacksonAutoConfiguration.class})
@Import(LiveStore.class)
@Testcontainers
class RunnerTest {

    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    private static final long LAKH = 1_00_000_00L;
    private static final int BAR = 5;

    @Autowired LiveStore store;

    private final PretendExchange exchange = new PretendExchange();
    private Instant now = Instant.ofEpochSecond(1_000_000);
    private Runner runner;
    private long id;

    private class PretendExchange implements Exchange {
        final List<Bar> bars = new ArrayList<>();
        final Map<String, Long> orders = new HashMap<>();
        final List<String> placed = new ArrayList<>();
        Filled outcome;
        boolean answerGetsLost;
        String refuse;

        @Override
        public Optional<Listed> find(String symbol) {
            return Optional.of(new Listed(symbol, null));
        }

        @Override
        public List<Bar> closedBars(String symbol, int seconds, int limit) {
            return List.copyOf(bars.subList(Math.max(0, bars.size() - limit), bars.size()));
        }

        @Override
        public long order(String requestId, String trader, String symbol, Side side, long quantity) {
            if (refuse != null) throw new Refused(refuse);
            long order = orders.computeIfAbsent(requestId, r -> {
                placed.add(side + " " + quantity);
                return 100L + orders.size();
            });
            if (answerGetsLost) throw new IllegalStateException("timeout");
            return order;
        }

        @Override
        public Optional<Filled> outcome(String trader, long orderId) {
            return Optional.ofNullable(outcome);
        }
    }

    @BeforeEach
    void start() {
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId z) { return this; }
            @Override public Instant instant() { return now; }
        };
        runner = new Runner(store, exchange, clock);
        id = store.create("asha", "TCS", new Crossover(1, 2), BAR, LAKH, now);
    }

    private void bar(long price) {
        now = now.plusSeconds(BAR);
        exchange.bars.add(new Bar(now.getEpochSecond() - BAR, price, price, price, price));
    }

    private LiveStrategy strategy() {
        return store.find(id).orElseThrow();
    }

    @Test
    void buysSellsAndKeepsItsOwnBooks() {
        bar(100_00);
        bar(110_00);
        runner.run();
        assertEquals(List.of("BUY 900"), exchange.placed); // 99% of a lakh, at 110 rupees
        runner.run();
        assertEquals(0, strategy().quantity(), "not known yet");

        exchange.outcome = new Filled(900, 900 * 110_50);
        runner.run();
        assertEquals(900, strategy().quantity());
        assertEquals(LAKH - 900 * 110_50, strategy().cash());

        exchange.outcome = null;
        bar(90_00);
        runner.run();
        exchange.outcome = new Filled(900, 900 * 89_00);
        runner.run();
        assertEquals(List.of("BUY 900", "SELL 900"), exchange.placed);
        assertEquals(0, strategy().quantity());
        assertEquals(LAKH - 900 * 21_50, strategy().cash());
    }

    @Test
    void aLostAnswerDoesNotBuyTwice() {
        bar(100_00);
        bar(110_00);
        exchange.answerGetsLost = true;
        runner.run();
        runner.run();
        exchange.answerGetsLost = false;
        runner.run();
        assertEquals(List.of("BUY 900"), exchange.placed);
        assertEquals(100, store.openDecision(id).orElseThrow().orderId());
    }

    @Test
    void oneBarIsOnlyJudgedOnce() {
        bar(110_00);
        bar(100_00);
        for (int i = 0; i < 3; i++) runner.run();
        assertEquals(exchange.bars.getLast().time(), strategy().lastBar());
        assertEquals(List.of(), exchange.placed);
    }

    @Test
    void aRefusedOrderStopsItAndSaysWhy() {
        bar(100_00);
        bar(110_00);
        exchange.refuse = "insufficient funds";
        runner.run();
        assertEquals(Status.FAILED, strategy().status());
        assertEquals("insufficient funds", strategy().reason());
        assertEquals(LAKH, strategy().cash());
        assertTrue(store.busy().isEmpty());
    }

    @Test
    void anOrderOnTheWayIsStillCountedAfterStop() {
        bar(100_00);
        bar(110_00);
        runner.run();
        assertFalse(store.stop("somebody else", id, now));
        assertTrue(store.stop("asha", id, now));
        exchange.outcome = new Filled(900, 900 * 110_00);
        runner.run();
        assertEquals(900, strategy().quantity());
        assertTrue(store.busy().isEmpty());
    }

    @Test
    void theSameOutcomeCountsOnce() {
        bar(100_00);
        bar(110_00);
        runner.run();
        var d = store.openDecision(id).orElseThrow();
        store.settled(d, 900, 900 * 110_00, now);
        store.settled(d, 900, 900 * 110_00, now);
        assertEquals(900, strategy().quantity());
    }
}
