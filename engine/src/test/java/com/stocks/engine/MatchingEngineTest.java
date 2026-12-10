package com.stocks.engine;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MatchingEngineTest {

    @Test
    void booksAreIsolatedPerSymbol() {
        MatchingEngine engine = new MatchingEngine();
        engine.submit(Order.limit(1, "RELIANCE", Side.SELL, 10_000, 5));

        MatchResult r = engine.submit(Order.limit(2, "TCS", Side.BUY, 10_000, 5));

        assertTrue(r.trades().isEmpty(), "a TCS buy must never match a RELIANCE sell");
        assertEquals(1, engine.book("RELIANCE").orElseThrow().restingOrderCount());
        assertEquals(1, engine.book("TCS").orElseThrow().restingOrderCount());
    }

    @Test
    void cancelOnUnknownSymbolIsANoOp() {
        assertFalse(new MatchingEngine().cancel("NOPE", 1).cancelled());
    }

    // ---------------------------------------------------------------------------------------------
    // Randomised tests: thousands of generated orders, then check properties that must ALWAYS hold.
    // A fixed seed makes any failure reproducible.
    // ---------------------------------------------------------------------------------------------

    private sealed interface Op permits Submit, Cancel {}
    private record Submit(long id, String symbol, Side side, OrderType type, long price, long qty) implements Op {}
    private record Cancel(String symbol, long id) implements Op {}

    private static List<Op> randomOps(long seed, int count) {
        Random rnd = new Random(seed);
        String[] symbols = {"RELIANCE", "TCS", "INFY"};
        List<Op> ops = new ArrayList<>();
        long nextId = 1;
        for (int i = 0; i < count; i++) {
            String symbol = symbols[rnd.nextInt(symbols.length)];
            if (nextId > 1 && rnd.nextInt(5) == 0) {
                ops.add(new Cancel(symbol, 1 + rnd.nextLong(nextId - 1)));
            } else {
                Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
                boolean market = rnd.nextInt(10) == 0;
                long price = market ? 0 : 9_900 + rnd.nextInt(21) * 10; // ₹99.00 – ₹101.00 in 10-paise ticks
                ops.add(new Submit(nextId++, symbol, side, market ? OrderType.MARKET : OrderType.LIMIT,
                        price, 1 + rnd.nextInt(50)));
            }
        }
        return ops;
    }

    private static List<Trade> run(MatchingEngine engine, List<Op> ops) {
        List<Trade> trades = new ArrayList<>();
        for (Op op : ops) {
            switch (op) {
                case Submit s -> trades.addAll(engine.submit(
                        new Order(s.id(), s.symbol(), s.side(), s.type(), s.price(), s.qty())).trades());
                case Cancel c -> engine.cancel(c.symbol(), c.id());
            }
        }
        return trades;
    }

    @Test
    void sameInputAlwaysProducesSameTrades() {
        List<Op> ops = randomOps(42, 20_000);

        List<Trade> first = run(new MatchingEngine(), ops);
        List<Trade> second = run(new MatchingEngine(), ops);

        assertFalse(first.isEmpty());
        assertEquals(first, second, "the engine must be deterministic: this is what makes crash-recovery replay safe");
    }

    @Test
    void invariantsHoldUnderRandomLoad() {
        MatchingEngine engine = new MatchingEngine();
        Map<Long, Submit> submitted = new HashMap<>();
        Map<Long, Long> tradedQty = new HashMap<>();
        Map<Long, Long> closedQty = new HashMap<>(); // expired + cancelled
        Set<String> tradeIds = new HashSet<>();

        for (Op op : randomOps(7, 20_000)) {
            switch (op) {
                case Submit s -> {
                    submitted.put(s.id(), s);
                    MatchResult r = engine.submit(new Order(s.id(), s.symbol(), s.side(), s.type(), s.price(), s.qty()));
                    closedQty.merge(s.id(), r.expiredQuantity(), Long::sum);
                    for (Trade t : r.trades()) {
                        assertTrue(tradeIds.add(t.tradeId()), "duplicate trade id " + t.tradeId());
                        tradedQty.merge(t.buyOrderId(), t.quantity(), Long::sum);
                        tradedQty.merge(t.sellOrderId(), t.quantity(), Long::sum);
                        assertPriceRespectsLimits(t, submitted.get(t.buyOrderId()), submitted.get(t.sellOrderId()));
                    }
                }
                case Cancel c -> {
                    CancelResult r = engine.cancel(c.symbol(), c.id());
                    closedQty.merge(c.id(), r.cancelledQuantity(), Long::sum);
                }
            }
            for (String sym : List.of("RELIANCE", "TCS", "INFY")) {
                engine.book(sym).ifPresent(MatchingEngineTest::assertNotCrossed);
            }
        }

        // Conservation: every share of every order is exactly one of traded, resting, expired or cancelled.
        for (Submit s : submitted.values()) {
            long resting = engine.book(s.symbol()).orElseThrow().remainingOf(s.id());
            long accounted = tradedQty.getOrDefault(s.id(), 0L) + resting + closedQty.getOrDefault(s.id(), 0L);
            assertEquals(s.qty(), accounted, "quantity leak on order " + s.id());
        }
    }

    private static void assertNotCrossed(OrderBook book) {
        if (book.bestBid().isPresent() && book.bestAsk().isPresent()) {
            assertTrue(book.bestBid().getAsLong() < book.bestAsk().getAsLong(),
                    "crossed book " + book.symbol() + ": " + book.bestBid() + " >= " + book.bestAsk());
        }
    }

    private static void assertPriceRespectsLimits(Trade t, Submit buy, Submit sell) {
        if (buy.type() == OrderType.LIMIT) assertTrue(t.price() <= buy.price(), "buyer paid above limit: " + t);
        if (sell.type() == OrderType.LIMIT) assertTrue(t.price() >= sell.price(), "seller got below limit: " + t);
    }
}
