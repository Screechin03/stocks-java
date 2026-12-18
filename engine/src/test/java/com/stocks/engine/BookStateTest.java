package com.stocks.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BookStateTest {

    @Test
    void timePriorityAndPartialFillsSurviveARestore() {
        OrderBook book = new OrderBook("TCS");
        book.submit(Order.limit(7, "TCS", Side.SELL, 100, 5)); // a higher ID that arrived FIRST
        book.submit(Order.limit(3, "TCS", Side.SELL, 100, 5));
        book.submit(Order.limit(8, "TCS", Side.BUY, 100, 2));  // takes 2 from order 7

        OrderBook restored = OrderBook.restore(book.state());

        assertEquals(List.of(7L, 3L), restored.orderIdsAt(Side.SELL, 100), "arrival order, not ID order");
        assertEquals(3, restored.remainingOf(7));
        assertEquals("TCS-2", restored.submit(Order.limit(9, "TCS", Side.BUY, 100, 1)).trades().getFirst().tradeId(),
                "trade IDs continue, they don't start over");
        assertTrue(restored.cancel(3).cancelled(), "restored orders can be cancelled");
    }

    /** The promise of a snapshot: from here on nobody can tell the restored book from the original. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5})
    void aRestoredBookBehavesIdenticallyForever(long seed) {
        Random random = new Random(seed);
        MatchingEngine original = new MatchingEngine();
        for (int id = 1; id <= 2_000; id++) step(original, random.nextLong(), id);

        MatchingEngine restored = MatchingEngine.restore(original.state());

        assertEquals(original.state(), restored.state());
        for (int id = 2_001; id <= 4_000; id++) {
            long dice = random.nextLong();
            assertEquals(step(original, dice, id), step(restored, dice, id), "diverged at order " + id);
        }
        assertEquals(original.state(), restored.state());
    }

    private static Object step(MatchingEngine engine, long dice, int id) {
        Random r = new Random(dice);
        String symbol = r.nextBoolean() ? "TCS" : "INFY";
        Side side = r.nextBoolean() ? Side.BUY : Side.SELL;
        return switch (r.nextInt(10)) {
            case 0 -> engine.submit(Order.market(id, symbol, side, 1 + r.nextInt(20)));
            case 1, 2 -> engine.cancel(symbol, 1 + r.nextInt(id));
            default -> engine.submit(Order.limit(id, symbol, side, 95 + r.nextInt(11), 1 + r.nextInt(20)));
        };
    }
}
