package com.stocks.order.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class MoneyTest {

    @Test
    void convertsRupeesToPaiseExactly() {
        assertEquals(10_050, Money.toPaise(new BigDecimal("100.50")));
        assertEquals(10_000, Money.toPaise(new BigDecimal("100")));
        assertEquals(10_050, Money.toPaise(new BigDecimal("100.500")), "trailing zeros are fine");
        assertEquals(1, Money.toPaise(new BigDecimal("0.01")));
    }

    @Test
    void rejectsFractionsOfAPaisaInsteadOfRounding() {
        assertThrows(IllegalArgumentException.class, () -> Money.toPaise(new BigDecimal("100.505")));
    }

    @Test
    void convertsPaiseBackToRupees() {
        assertEquals(new BigDecimal("100.50"), Money.toRupees(10_050));
    }
}
