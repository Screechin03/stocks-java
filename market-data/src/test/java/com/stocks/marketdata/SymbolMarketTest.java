package com.stocks.marketdata;

import com.stocks.marketdata.SymbolMarket.Level;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SymbolMarketTest {

    private final SymbolMarket market = new SymbolMarket("TCS");
    private long sequence;

    private void trade(long second, long price, long qty) {
        market.onTrade(++sequence, second * 1000, price, qty, "BUY");
    }

    @Test
    void tradesInTheSameFiveSecondsShareACandle() {
        trade(100, 10, 1);
        trade(102, 14, 2);
        trade(104, 8, 3);
        trade(105, 9, 4); // next bucket

        assertEquals(List.of(new Candle(100, 10, 14, 8, 8, 6), new Candle(105, 9, 9, 9, 9, 4)),
                market.candles(5, 10));
    }

    @Test
    void smallCandlesMergeIntoBiggerOnes() {
        trade(120, 10, 1);
        trade(130, 20, 1);
        trade(179, 5, 1);
        trade(180, 7, 1);

        assertEquals(List.of(new Candle(120, 10, 20, 5, 5, 3), new Candle(180, 7, 7, 7, 7, 1)), market.candles(60, 10));
        assertEquals(1, market.candles(60, 1).size(), "limit keeps the newest");
        assertEquals(180, market.candles(60, 1).getFirst().time());
    }

    @Test
    void redeliveredTradesAreCountedOnce() {
        market.onTrade(1, 100_000, 10, 5, "BUY");
        market.onTrade(1, 100_000, 10, 5, "BUY");
        assertEquals(5, market.candles(5, 1).getFirst().volume());
    }

    @Test
    void manyTradesConflateIntoOneFrame() {
        for (int i = 1; i <= 500; i++) trade(100, i, 1);

        SymbolMarket.Quote frame = market.takeChanges();
        assertEquals(500, frame.last());
        assertEquals(500, frame.candle().volume(), "no volume is lost, only intermediate prices");
        assertEquals(20, frame.trades().size());
        assertNull(market.takeChanges(), "nothing new, nothing to send");
    }

    @Test
    void unchangedBookSendsNothing() {
        market.onBook(List.of(new Level(10, 1)), List.of());
        assertNotNull(market.takeChanges());
        market.onBook(List.of(new Level(10, 1)), List.of());
        assertNull(market.takeChanges());
    }

    @Test
    void dayStatsAddUp() {
        market.onTrade(1, 1_000, 100, 10, "BUY");
        market.onTrade(2, 2_000, 130, 10, "SELL");
        market.onTrade(3, 3_000, 90, 20, "BUY");

        DayStats day = market.snapshot().day();
        assertEquals(new DayStats(0, 0, 100, 130, 90, 40, 100 * 10 + 130 * 10 + 90 * 20, 30), day);
    }

    @Test
    void aNewDayStartsAtMidnightInIndiaAndRemembersTheLastPrice() {
        long midnight = java.time.Instant.parse("2026-12-18T18:30:00Z").toEpochMilli(); // = 19 December, 00:00 IST
        market.onTrade(1, midnight - 1, 100, 10, "BUY");
        market.onTrade(2, midnight, 110, 5, "BUY");

        DayStats day = market.snapshot().day();
        assertEquals(100, day.previousClose());
        assertEquals(110, day.open());
        assertEquals(110, day.low(), "yesterday's prices don't count");
        assertEquals(5, day.volume());
    }
}
