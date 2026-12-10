package com.stocks.engine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OrderTest {

    @Test
    void newOrderHasFullQuantityRemaining() {
        Order order = Order.limit(1, "RELIANCE", Side.BUY, 10_000, 5); // ₹100.00 × 5
        assertEquals(5, order.remaining());
        assertEquals(0, order.filled());
        assertFalse(order.isFilled());
    }

    @Test
    void partialFillReducesRemaining() {
        Order order = Order.limit(1, "RELIANCE", Side.BUY, 10_000, 5);
        order.fill(2);
        assertEquals(3, order.remaining());
        assertEquals(2, order.filled());
        assertFalse(order.isFilled());
    }

    @Test
    void fullFillMarksOrderFilled() {
        Order order = Order.limit(1, "RELIANCE", Side.BUY, 10_000, 5);
        order.fill(5);
        assertTrue(order.isFilled());
    }

    @Test
    void overfillIsRejected() {
        Order order = Order.limit(1, "RELIANCE", Side.BUY, 10_000, 5);
        assertThrows(IllegalArgumentException.class, () -> order.fill(6));
        assertEquals(5, order.remaining(), "a failed fill must not change state");
    }

    @Test
    void zeroOrNegativeFillIsRejected() {
        Order order = Order.limit(1, "RELIANCE", Side.BUY, 10_000, 5);
        assertThrows(IllegalArgumentException.class, () -> order.fill(0));
        assertThrows(IllegalArgumentException.class, () -> order.fill(-1));
    }

    @Test
    void invalidOrdersCannotBeCreated() {
        assertThrows(IllegalArgumentException.class, () -> Order.limit(1, "RELIANCE", Side.BUY, 10_000, 0));
        assertThrows(IllegalArgumentException.class, () -> Order.limit(1, "RELIANCE", Side.BUY, 0, 5));
        assertThrows(IllegalArgumentException.class, () -> Order.limit(1, " ", Side.BUY, 10_000, 5));
        assertThrows(IllegalArgumentException.class,
                () -> new Order(1, "RELIANCE", Side.BUY, OrderType.MARKET, 10_000, 5));
        assertThrows(NullPointerException.class,
                () -> new Order(1, "RELIANCE", null, OrderType.LIMIT, 10_000, 5));
    }
}
