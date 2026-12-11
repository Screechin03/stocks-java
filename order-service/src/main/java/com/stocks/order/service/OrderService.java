package com.stocks.order.service;

import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.order.config.ExchangeProperties;
import com.stocks.order.domain.Money;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.messaging.EngineGateway;
import com.stocks.order.messaging.EngineGateway.EngineUnavailableException;
import com.stocks.order.service.OrderExceptions.OrderNotCancellableException;
import com.stocks.order.service.OrderExceptions.OrderNotFoundException;
import com.stocks.order.service.OrderExceptions.OrderRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Locale;

/**
 * Business rules for orders. Knows nothing about HTTP (that's the controller) or about how the engine is
 * reached (that's EngineGateway). All dependencies arrive through the constructor; this class never
 * calls `new` on a collaborator, which is exactly what makes it easy to unit test with fakes.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final ExchangeProperties exchange;
    private final OrderStore store;
    private final EngineGateway engine;
    private final OrderIdGenerator ids;
    private final Clock clock;

    public OrderService(ExchangeProperties exchange, OrderStore store, EngineGateway engine,
                        OrderIdGenerator ids, Clock clock) {
        this.exchange = exchange;
        this.store = store;
        this.engine = engine;
        this.ids = ids;
        this.clock = clock;
    }

    public OrderRecord place(String traderId, PlaceOrderCommand cmd) {
        String symbol = requireKnownSymbol(cmd.symbol());
        if (cmd.quantity() > exchange.maxQuantity()) {
            throw new OrderRejectedException("quantity " + cmd.quantity() + " exceeds max " + exchange.maxQuantity());
        }
        long pricePaise = validatePrice(cmd);

        OrderRecord order = OrderRecord.newOrder(ids.next(), traderId, symbol, cmd.side(), cmd.type(),
                pricePaise, cmd.quantity(), clock.instant());

        // ORDER MATTERS: save first, then publish. Engine events for this order can arrive within milliseconds;
        // if the order weren't stored yet, those updates would be silently dropped.
        store.save(order);
        try {
            engine.submit(new NewOrder(order.id(), symbol, cmd.side(), cmd.type(), pricePaise, cmd.quantity()));
        } catch (EngineUnavailableException e) {
            // We stored the order but couldn't hand it to Kafka. This is the "dual write" problem: two systems
            // (our store + Kafka) can't be updated atomically. Phase 4 solves it properly with the Outbox pattern.
            store.update(order.id(), o -> o.rejectLocally("engine unavailable", clock.instant()));
            throw e;
        }

        log.info("accepted order {} {} {} {} x{} @{} for {}", order.id(), cmd.side(), cmd.type(), symbol,
                cmd.quantity(), pricePaise, traderId);
        return order;
    }

    public OrderRecord get(String traderId, long orderId) {
        return store.findById(orderId)
                .filter(o -> o.traderId().equals(traderId)) // someone else's order looks exactly like a missing one
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    /** Asks the engine to cancel. The result arrives asynchronously; poll GET /orders/{id} to see CANCELLED. */
    public OrderRecord requestCancel(String traderId, long orderId) {
        OrderRecord order = get(traderId, orderId);
        if (!order.isActive()) {
            throw new OrderNotCancellableException(orderId, order.status());
        }
        engine.cancel(new CancelOrder(orderId, order.symbol()));
        return order;
    }

    private String requireKnownSymbol(String raw) {
        String symbol = raw.trim().toUpperCase(Locale.ROOT);
        if (!exchange.symbols().contains(symbol)) {
            throw new OrderRejectedException("unknown symbol " + symbol);
        }
        return symbol;
    }

    private long validatePrice(PlaceOrderCommand cmd) {
        if (cmd.type() == OrderType.MARKET) {
            if (cmd.price() != null) {
                throw new OrderRejectedException("market orders must not have a price");
            }
            return 0;
        }
        if (cmd.price() == null) {
            throw new OrderRejectedException("limit orders need a price");
        }
        long paise;
        try {
            paise = Money.toPaise(cmd.price());
        } catch (IllegalArgumentException e) {
            throw new OrderRejectedException(e.getMessage());
        }
        if (paise <= 0) {
            throw new OrderRejectedException("price must be positive");
        }
        if (paise % exchange.tickSizePaise() != 0) {
            throw new OrderRejectedException("price must be a multiple of ₹"
                    + Money.toRupees(exchange.tickSizePaise()) + " (tick size)");
        }
        return paise;
    }
}
