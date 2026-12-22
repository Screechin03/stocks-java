package com.stocks.order.service;

import com.stocks.contracts.EngineEvent;
import com.stocks.contracts.EngineEvent.OrderState;
import com.stocks.contracts.EngineEvent.OrderUpdated;
import com.stocks.contracts.EngineEvent.TradeExecuted;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.OrderStatus;
import com.stocks.order.support.InMemoryOrderStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Hand-written engine events in, order states out. Focus: idempotency under duplicates and replays. */
class OrderStatusUpdaterTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-10T09:15:00Z"), ZoneOffset.UTC);
    private InMemoryOrderStore store;
    private OrderStatusUpdater updater;

    @BeforeEach
    void setUp() {
        store = new InMemoryOrderStore();
        updater = new OrderStatusUpdater(store, clock);
        store.save(OrderRecord.newOrder(1, "alice", "TCS", Side.SELL, OrderType.LIMIT, 350_000, 10, clock.instant()));
        store.save(OrderRecord.newOrder(2, "bob", "TCS", Side.BUY, OrderType.LIMIT, 350_000, 4, clock.instant()));
    }

    private OrderRecord order(long id) {
        return store.findById(id).orElseThrow();
    }

    private void apply(EngineEvent... events) {
        updater.apply(List.of(events));
    }

    private static TradeExecuted trade(long seq, long buyRemaining, long sellRemaining) {
        return new TradeExecuted("TCS-" + seq, "TCS", seq, "TCS-t" + seq, 350_000, 4, 2, 1, Side.BUY,
                buyRemaining, sellRemaining);
    }

    private static OrderUpdated update(long seq, long orderId, OrderState state, long remaining, long released) {
        return new OrderUpdated("TCS-" + seq, "TCS", seq, orderId, state, remaining, released, null);
    }

    @Test
    void aTradeUpdatesBothBuyerAndSeller() {
        apply(update(1, 1, OrderState.OPEN, 10, 0));
        apply(trade(2, 0, 6));
        apply(update(3, 2, OrderState.FILLED, 0, 0));

        assertEquals(OrderStatus.PARTIALLY_FILLED, order(1).status(), "the resting seller learns from the trade");
        assertEquals(4, order(1).filledQuantity());
        assertEquals(OrderStatus.FILLED, order(2).status());
        assertEquals(4, order(2).filledQuantity());
    }

    @Test
    void duplicateEventsChangeNothing() {
        apply(trade(2, 0, 6));
        OrderRecord once = order(1);

        apply(trade(2, 0, 6)); // Kafka redelivered it

        assertEquals(once, order(1));
        assertEquals(4, order(1).filledQuantity(), "with deltas (+4 twice) this would wrongly be 8");
    }

    @Test
    void staleEventsCannotOverwriteNewerState() {
        apply(update(1, 1, OrderState.OPEN, 10, 0));
        apply(update(5, 1, OrderState.CANCELLED, 0, 10));

        apply(update(1, 1, OrderState.OPEN, 10, 0)); // old event replayed after a consumer restart

        assertEquals(OrderStatus.CANCELLED, order(1).status());
    }

    @Test
    void filledQuantityIsDerivedFromRemainingAndReleased() {
        apply(trade(2, 0, 6));                                 // seller filled 4 of 10
        apply(update(3, 1, OrderState.CANCELLED, 0, 6));       // the other 6 cancelled

        assertEquals(OrderStatus.CANCELLED, order(1).status());
        assertEquals(4, order(1).filledQuantity(), "10 - 0 resting - 6 released = 4 filled");
    }

    @Test
    void eventsForUnknownOrdersAreIgnored() {
        assertDoesNotThrow(() -> apply(update(1, 999, OrderState.OPEN, 1, 0)));
        assertTrue(store.findById(999).isEmpty());
    }

    @Test
    void oneBatchCanChangeAnOrderSeveralTimes() {
        apply(update(1, 1, OrderState.OPEN, 10, 0), trade(2, 0, 6), update(3, 2, OrderState.FILLED, 0, 0),
                trade(2, 0, 6), update(4, 1, OrderState.CANCELLED, 0, 6)); // with a duplicate in the middle

        assertEquals(OrderStatus.FILLED, order(2).status());
        assertEquals(OrderStatus.CANCELLED, order(1).status());
        assertEquals(4, order(1).filledQuantity());
    }
}
