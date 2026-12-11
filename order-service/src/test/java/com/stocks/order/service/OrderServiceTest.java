package com.stocks.order.service;

import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import com.stocks.order.config.ExchangeProperties;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.OrderStatus;
import com.stocks.order.messaging.EngineGateway;
import com.stocks.order.messaging.EngineGateway.EngineUnavailableException;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * A plain unit test: NO Spring context, NO Kafka. We build OrderService by hand with `new`, passing fakes.
 * Only possible because OrderService receives its dependencies through the constructor. Runs in milliseconds.
 */
class OrderServiceTest {

    /** A hand-written fake: records what it was asked to do instead of talking to Kafka. */
    static class RecordingGateway implements EngineGateway {
        final List<NewOrder> submitted = new ArrayList<>();
        final List<CancelOrder> cancelled = new ArrayList<>();
        OrderStore storeToCheck;
        boolean orderWasStoredBeforeSubmit;
        boolean kafkaDown;
        long lastAttemptedId;

        @Override
        public void submit(NewOrder command) {
            lastAttemptedId = command.orderId();
            orderWasStoredBeforeSubmit = storeToCheck.findById(command.orderId()).isPresent();
            if (kafkaDown) throw new EngineUnavailableException(new RuntimeException("broker unreachable"));
            submitted.add(command);
        }

        @Override
        public void cancel(CancelOrder command) {
            if (kafkaDown) throw new EngineUnavailableException(new RuntimeException("broker unreachable"));
            cancelled.add(command);
        }
    }

    private static final Instant NOW = Instant.parse("2026-12-10T09:15:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private InMemoryOrderStore store;
    private RecordingGateway gateway;
    private OrderService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryOrderStore();
        gateway = new RecordingGateway();
        gateway.storeToCheck = store;
        ExchangeProperties props = new ExchangeProperties(Set.of("RELIANCE", "TCS"), 5, 1_000);
        service = new OrderService(props, store, gateway, new OrderIdGenerator(CLOCK), CLOCK);
    }

    private static PlaceOrderCommand limit(String symbol, String price, long qty) {
        return new PlaceOrderCommand(symbol, Side.BUY, OrderType.LIMIT, new BigDecimal(price), qty);
    }

    @Test
    void validLimitOrderIsStoredAsPendingAndPublishedInPaise() {
        OrderRecord o = service.place("alice", limit("reliance", "100.50", 10));

        assertEquals(OrderStatus.PENDING_NEW, o.status());
        assertEquals("RELIANCE", o.symbol(), "symbol is normalised to upper case");
        assertEquals(10_050, o.pricePaise());
        assertEquals(NOW, o.createdAt());
        assertEquals(new NewOrder(o.id(), "RELIANCE", Side.BUY, OrderType.LIMIT, 10_050, 10), gateway.submitted.getFirst());
    }

    @Test
    void orderIsSavedBeforeItIsPublished() {
        service.place("alice", limit("RELIANCE", "100", 1));
        assertTrue(gateway.orderWasStoredBeforeSubmit,
                "if we published first, the engine's events could arrive before the order exists");
    }

    @Test
    void idsKeepIncreasingAcrossRestarts() {
        long beforeRestart = new OrderIdGenerator(CLOCK).next();
        long afterRestart = new OrderIdGenerator(Clock.offset(CLOCK, java.time.Duration.ofSeconds(1))).next();
        assertTrue(afterRestart > beforeRestart);
    }

    @Test
    void kafkaDownMeansRejectedOrderAndAnError() {
        gateway.kafkaDown = true;

        assertThrows(EngineUnavailableException.class, () -> service.place("alice", limit("RELIANCE", "100", 1)));

        OrderRecord stored = store.findById(gateway.lastAttemptedId).orElseThrow();
        assertEquals(OrderStatus.REJECTED, stored.status(), "the client got a 503, so the order must not look live");
        assertEquals("engine unavailable", stored.rejectReason());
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
    void cancelIsPublishedOnlyForActiveOrders() {
        long id = service.place("alice", limit("RELIANCE", "100", 1)).id();

        service.requestCancel("alice", id);
        assertEquals(List.of(new CancelOrder(id, "RELIANCE")), gateway.cancelled);

        store.update(id, o -> o.applyTrade(0, 1, NOW)); // now FILLED
        assertThrows(OrderNotCancellableException.class, () -> service.requestCancel("alice", id));
    }
}
