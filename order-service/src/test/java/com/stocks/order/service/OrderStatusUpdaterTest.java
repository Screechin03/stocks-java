package com.stocks.order.service;

import com.stocks.engine.MatchingEngine;
import com.stocks.engine.Order;
import com.stocks.engine.OrderType;
import com.stocks.engine.Side;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.OrderStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

/** Feeds REAL engine output into the updater and checks the resulting order statuses. No Spring. */
class OrderStatusUpdaterTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-10T09:15:00Z"), ZoneOffset.UTC);
    private InMemoryOrderStore store;
    private OrderStatusUpdater updater;
    private MatchingEngine engine;

    @BeforeEach
    void setUp() {
        store = new InMemoryOrderStore();
        updater = new OrderStatusUpdater(store, clock);
        engine = new MatchingEngine();
    }

    /** Store the order as the service would, then run it through the engine and the updater. */
    private void place(long id, Side side, OrderType type, long price, long qty) {
        store.save(OrderRecord.newOrder(id, "t" + id, "RELIANCE", side, type, price, qty, clock.instant()));
        updater.onMatchResult(engine.submit(new Order(id, "RELIANCE", side, type, price, qty)));
    }

    private OrderRecord order(long id) {
        return store.findById(id).orElseThrow();
    }

    @Test
    void restingOrderBecomesOpen() {
        place(1, Side.BUY, OrderType.LIMIT, 10_000, 5);
        assertEquals(OrderStatus.OPEN, order(1).status());
    }

    @Test
    void oneIncomingOrderUpdatesEveryRestingOrderItFills() {
        place(1, Side.BUY, OrderType.LIMIT, 10_000, 5); // A
        place(2, Side.BUY, OrderType.LIMIT, 10_000, 3); // B
        place(3, Side.SELL, OrderType.MARKET, 0, 7);    // sells 5 to A, 2 to B

        assertEquals(OrderStatus.FILLED, order(1).status());
        assertEquals(5, order(1).filledQuantity());
        assertEquals(OrderStatus.PARTIALLY_FILLED, order(2).status(), "makers learn about fills only via trades");
        assertEquals(2, order(2).filledQuantity());
        assertEquals(OrderStatus.FILLED, order(3).status());
        assertEquals(7, order(3).filledQuantity());
    }

    @Test
    void incomingLimitThatPartlyFillsAndRestsIsPartiallyFilled() {
        place(1, Side.SELL, OrderType.LIMIT, 10_000, 4);
        place(2, Side.BUY, OrderType.LIMIT, 10_100, 10);

        assertEquals(OrderStatus.PARTIALLY_FILLED, order(2).status());
        assertEquals(4, order(2).filledQuantity());
    }

    @Test
    void marketOrderWithoutEnoughLiquidityExpires() {
        place(1, Side.SELL, OrderType.LIMIT, 10_000, 2);
        place(2, Side.BUY, OrderType.MARKET, 0, 5);

        assertEquals(OrderStatus.EXPIRED, order(2).status());
        assertEquals(2, order(2).filledQuantity());
    }

    @Test
    void successfulCancelMarksCancelledButAFailedOneChangesNothing() {
        place(1, Side.BUY, OrderType.LIMIT, 10_000, 5);
        updater.onCancelResult(engine.cancel("RELIANCE", 1));
        assertEquals(OrderStatus.CANCELLED, order(1).status());

        place(2, Side.BUY, OrderType.LIMIT, 10_000, 5);
        place(3, Side.SELL, OrderType.LIMIT, 10_000, 5);  // fills order 2 completely
        updater.onCancelResult(engine.cancel("RELIANCE", 2)); // too late
        assertEquals(OrderStatus.FILLED, order(2).status());
    }
}
