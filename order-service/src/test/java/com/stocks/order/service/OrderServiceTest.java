package com.stocks.order.service;

import com.stocks.engine.Order;
import com.stocks.engine.OrderType;
import com.stocks.engine.Side;
import com.stocks.order.config.ExchangeProperties;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.OrderStatus;
import com.stocks.order.matching.BookDepth;
import com.stocks.order.matching.EngineGateway;
import com.stocks.order.service.OrderExceptions.OrderNotCancellableException;
import com.stocks.order.service.OrderExceptions.OrderNotFoundException;
import com.stocks.order.service.OrderExceptions.OrderRejectedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A plain unit test: NO Spring context. We build OrderService by hand with `new`, passing fakes.
 * This is only possible because OrderService receives its dependencies through the constructor
 * instead of creating them itself. Runs in milliseconds.
 */
class OrderServiceTest {

    /** A hand-written fake: records what it was asked to do instead of running an engine. */
    static class RecordingGateway implements EngineGateway {
        final List<Order> submitted = new ArrayList<>();
        final List<Long> cancelled = new ArrayList<>();
        OrderStore storeToCheck;
        boolean orderWasStoredBeforeSubmit;

        @Override
        public void submit(Order order) {
            orderWasStoredBeforeSubmit = storeToCheck.findById(order.id()).isPresent();
            submitted.add(order);
        }

        @Override
        public void cancel(String symbol, long orderId) {
            cancelled.add(orderId);
        }

        @Override
        public CompletableFuture<BookDepth> depth(String symbol, int levels) {
            return CompletableFuture.completedFuture(new BookDepth(symbol, List.of(), List.of()));
        }
    }

    private static final Instant NOW = Instant.parse("2026-12-10T09:15:00Z");

    private InMemoryOrderStore store;
    private RecordingGateway gateway;
    private OrderService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryOrderStore();
        gateway = new RecordingGateway();
        gateway.storeToCheck = store;
        ExchangeProperties props = new ExchangeProperties(Set.of("RELIANCE", "TCS"), 5, 1_000);
        service = new OrderService(props, store, gateway, new OrderIdGenerator(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static PlaceOrderCommand limit(String symbol, String price, long qty) {
        return new PlaceOrderCommand(symbol, Side.BUY, OrderType.LIMIT, new BigDecimal(price), qty);
    }

    @Test
    void validLimitOrderIsStoredAsPendingAndSentToEngineInPaise() {
        OrderRecord o = service.place("alice", limit("reliance", "100.50", 10));

        assertEquals(OrderStatus.PENDING_NEW, o.status());
        assertEquals("RELIANCE", o.symbol(), "symbol is normalised to upper case");
        assertEquals(10_050, o.pricePaise());
        assertEquals(NOW, o.createdAt());
        assertEquals(1, gateway.submitted.size());
        assertEquals(10_050, gateway.submitted.getFirst().price());
    }

    @Test
    void orderIsSavedBeforeItIsSubmitted() {
        service.place("alice", limit("RELIANCE", "100", 1));
        assertTrue(gateway.orderWasStoredBeforeSubmit,
                "if submit happened first, the engine's update could arrive before the order exists");
    }

    @Test
    void businessRulesRejectBadOrders() {
        assertThrows(OrderRejectedException.class, () -> service.place("alice", limit("NOPE", "100", 1)));
        assertThrows(OrderRejectedException.class, () -> service.place("alice", limit("RELIANCE", "100.03", 1)),
                "₹100.03 is not a multiple of the ₹0.05 tick");
        assertThrows(OrderRejectedException.class, () -> service.place("alice", limit("RELIANCE", "100.001", 1)));
        assertThrows(OrderRejectedException.class, () -> service.place("alice", limit("RELIANCE", "0", 1)));
        assertThrows(OrderRejectedException.class, () -> service.place("alice", limit("RELIANCE", "100", 1_001)));
        assertThrows(OrderRejectedException.class, () -> service.place("alice",
                new PlaceOrderCommand("RELIANCE", Side.BUY, OrderType.LIMIT, null, 1)));
        assertThrows(OrderRejectedException.class, () -> service.place("alice",
                new PlaceOrderCommand("RELIANCE", Side.BUY, OrderType.MARKET, new BigDecimal("100"), 1)));

        assertTrue(gateway.submitted.isEmpty(), "rejected orders must never reach the engine");
    }

    @Test
    void tradersCannotSeeOrCancelEachOthersOrders() {
        long id = service.place("alice", limit("RELIANCE", "100", 1)).id();

        assertThrows(OrderNotFoundException.class, () -> service.get("bob", id));
        assertThrows(OrderNotFoundException.class, () -> service.requestCancel("bob", id));
        assertTrue(gateway.cancelled.isEmpty());
    }

    @Test
    void cancelIsForwardedOnlyForActiveOrders() {
        long id = service.place("alice", limit("RELIANCE", "100", 1)).id();

        service.requestCancel("alice", id);
        assertEquals(List.of(id), gateway.cancelled);

        store.update(id, o -> o.withStatus(OrderStatus.FILLED, null, NOW));
        assertThrows(OrderNotCancellableException.class, () -> service.requestCancel("alice", id));
    }
}
