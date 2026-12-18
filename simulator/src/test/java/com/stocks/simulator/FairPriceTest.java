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
}
