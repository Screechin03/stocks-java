package com.stocks.simulator;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class FairPriceTest {

    private final Random random = new Random(1);

    @Test
    void glidesToTheTargetInsteadOfJumping() {
        FairPrice fair = new FairPrice(250_000, 200_000, 300_000);
        fair.setTarget(270_000);
        assertEquals(1, fair.direction());
        assertTrue(fair.next(0, random) < 252_000, "first step is small");
        long price = 0;
        for (int i = 0; i < 60; i++) price = fair.next(0, random);
        assertEquals(270_000, price, 3_000);
        assertEquals(0, fair.direction());
    }

    @Test
    void targetStaysInsideTheBand() {
        FairPrice fair = new FairPrice(250_000, 200_000, 300_000);
        assertEquals(297_000, fair.setTarget(999_999_999));
        assertEquals(202_000, fair.setTarget(1));
    }

    @Test
    void sellingALotOfSharesMakesTheMakerAskMore() {
        FairPrice neutral = new FairPrice(250_000, 200_000, 300_000);
        FairPrice soldOut = new FairPrice(250_000, 200_000, 300_000);
        assertTrue(soldOut.next(-5_000, new Random(3)) > neutral.next(0, new Random(3)) + 2_000);
    }

    @Test
    void aFollowedPriceSticksToTheRealOneEvenAfterBigOrders() {
        FairPrice nifty = new FairPrice(2_570_000, 2_000_000, 3_000_000, true);
        nifty.setTarget(2_580_000);
        java.util.Random random = new java.util.Random(7);
        long price = 0;
        for (int i = 0; i < 200; i++) price = nifty.next(-50_000, random); // players bought 50,000
        assertEquals(2_580_000, price, 2_580_000 * 0.001);
    }

    @Test
    void moreVolatilityMakesItWanderMore() {
        assertTrue(wander(5) > 3 * wander(0.2), "5 times the volatility wanders much further than 0.2 times");
    }

    /** The typical distance from the start over many ticks, with the same random numbers. */
    private static double wander(double volatility) {
        FairPrice fair = new FairPrice(250_000, 200_000, 300_000);
        fair.setDials(new Dials(volatility, 0, 1, 1, 1));
        java.util.Random random = new java.util.Random(7);
        double sum = 0;
        for (int i = 0; i < 400; i++) sum += Math.abs(fair.next(0, random) - 250_000);
        return sum / 400;
    }

    @Test
    void aShockJumpsAtOnceButStaysInsideTheBand() {
        FairPrice fair = new FairPrice(250_000, 200_000, 300_000);
        assertEquals(237_500, fair.jump(-0.05));
        assertEquals(237_500, fair.next(0, new java.util.Random(1)), 300, "the very next price is already there");
        assertEquals(297_000, fair.jump(0.5), "1% inside the upper band");
    }

    @Test
    void aTrendMovesTheTargetEveryTick() {
        FairPrice fair = new FairPrice(250_000, 200_000, 300_000);
        for (int i = 0; i < 120; i++) fair.drift(0.01 / 120); // 1% per minute, ticks of half a second
        assertEquals(252_500, fair.target(), 30);
    }

    @Test
    void dialsOutOfRangeAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Dials(0, 0, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Dials(1, 3, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Dials(1, 0, 1, 1, Double.NaN));
    }
}
