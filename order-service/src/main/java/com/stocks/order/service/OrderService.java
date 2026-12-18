package com.stocks.order.service;

import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import com.stocks.order.config.ExchangeProperties;
import com.stocks.order.config.ExchangeProperties.PriceBand;
import com.stocks.order.domain.Money;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.ledger.LedgerClient;
import com.stocks.order.ledger.LedgerClient.HoldOutcome;
import com.stocks.order.ledger.LedgerClient.HoldRequest;
import com.stocks.order.service.OrderExceptions.OrderNotCancellableException;
import com.stocks.order.service.OrderExceptions.OrderNotFoundException;
import com.stocks.order.service.OrderExceptions.OrderRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Locale;

/**
 * Business rules for orders. Knows nothing about HTTP, Kafka or SQL: it talks to OrderStore and LedgerClient
 * interfaces. All dependencies arrive through the constructor, which is what makes it unit-testable with fakes.
 *
 * Deliberately NOT @Transactional. place() calls the ledger over HTTP, and a database transaction must never stay
 * open across a network call: it would hold a pooled connection (and possibly row locks) for as long as the
 * remote service takes. The short transaction lives inside OrderStore.insertWithCommand instead.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final ExchangeProperties exchange;
    private final OrderStore store;
    private final LedgerClient ledger;
    private final OrderIdGenerator ids;
    private final Clock clock;

    public OrderService(ExchangeProperties exchange, OrderStore store, LedgerClient ledger,
                        OrderIdGenerator ids, Clock clock) {
        this.exchange = exchange;
        this.store = store;
        this.ledger = ledger;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * 1. validate   2. reserve funds in the ledger   3. save order + outbox row in ONE transaction
     * A tiny SAGA: a multi-service operation without a distributed transaction, where each step has an undo.
     *
     * Every way this can go wrong after step 2 started (ledger timeout, database error, this process dying) leaves
     * the hold INTENT behind, and HoldSweeper releases the hold. So there is no undo code in here at all.
     */
    public OrderRecord place(String traderId, PlaceOrderCommand cmd) {
        String symbol = requireKnownSymbol(cmd.symbol());
        PriceBand band = exchange.instruments().get(symbol);
        if (cmd.quantity() > exchange.maxQuantity()) {
            throw new OrderRejectedException("quantity " + cmd.quantity() + " exceeds max " + exchange.maxQuantity());
        }
        long pricePaise = validatePrice(cmd, band);

        OrderRecord order = OrderRecord.newOrder(ids.next(), traderId, symbol, cmd.side(), cmd.type(),
                pricePaise, cmd.quantity(), clock.instant());

        // Step 2: reserve BEFORE the order can reach the engine. The engine never checks balances.
        long holdPrice = cmd.side() == Side.SELL ? 0
                : cmd.type() == OrderType.MARKET ? Money.toPaise(band.upper()) // worst case a market buy can pay
                : pricePaise;
        store.beginHold(order.id());
        HoldOutcome hold = ledger.placeHold(new HoldRequest(order.id(), traderId, symbol, cmd.side(),
                cmd.quantity(), holdPrice));
        if (hold == HoldOutcome.INSUFFICIENT_FUNDS) {
            store.forgetHold(order.id());
            throw new OrderRejectedException(cmd.side() == Side.BUY ? "insufficient funds" : "insufficient shares");
        }

        // Step 3: order + its outbox message, atomically.
        store.insertWithCommand(order,
                new NewOrder(order.id(), symbol, cmd.side(), cmd.type(), pricePaise, cmd.quantity()));

        log.info("accepted order {} {} {} {} x{} @{} for {}", order.id(), cmd.side(), cmd.type(), symbol,
                cmd.quantity(), pricePaise, traderId);
        return order;
    }

    public OrderRecord get(String traderId, long orderId) {
        return store.findById(orderId)
                .filter(o -> o.traderId().equals(traderId)) // someone else's order looks exactly like a missing one
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    public List<OrderRecord> recent(String traderId) {
        return store.findRecent(traderId);
    }

    public List<OrderRecord> active(String traderId, String symbol) {
        return store.findActive(traderId, requireKnownSymbol(symbol));
    }

    /** Queues a cancel for the engine. The result arrives asynchronously as a CANCELLED event. */
    public OrderRecord requestCancel(String traderId, long orderId) {
        OrderRecord order = get(traderId, orderId);
        if (!order.isActive()) {
            throw new OrderNotCancellableException(orderId, order.status());
        }
        store.appendCommand(new CancelOrder(orderId, order.symbol()));
        return order;
    }

    private String requireKnownSymbol(String raw) {
        String symbol = raw.trim().toUpperCase(Locale.ROOT);
        if (!exchange.symbols().contains(symbol)) {
            throw new OrderRejectedException("unknown symbol " + symbol);
        }
        return symbol;
    }

    private long validatePrice(PlaceOrderCommand cmd, PriceBand band) {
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
        if (paise % exchange.tickSizePaise() != 0) {
            throw new OrderRejectedException("price must be a multiple of ₹"
                    + Money.toRupees(exchange.tickSizePaise()) + " (tick size)");
        }
        long lower = Money.toPaise(band.lower());
        long upper = Money.toPaise(band.upper());
        if (paise < lower || paise > upper) {
            throw new OrderRejectedException("price outside today's band ₹" + Money.toRupees(lower)
                    + " – ₹" + Money.toRupees(upper));
        }
        return paise;
    }
}
