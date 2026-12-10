package com.stocks.order.matching;

import com.stocks.engine.Order;

import java.util.concurrent.CompletableFuture;

/**
 * How the order service talks to the matching engine. The service depends on THIS INTERFACE, never on an
 * implementation. Today the implementation runs the engine in-process; in Phase 3 a Kafka implementation
 * replaces it and OrderService does not change by a single line. That is the point of dependency injection.
 *
 * submit/cancel are fire-and-forget: results arrive later through {@link EngineEventListener}.
 */
public interface EngineGateway {

    void submit(Order order);

    void cancel(String symbol, long orderId);

    CompletableFuture<BookDepth> depth(String symbol, int levels);
}
