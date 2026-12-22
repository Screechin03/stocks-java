package com.stocks.order.service;

import com.stocks.contracts.OrderCommand;
import com.stocks.order.domain.OrderRecord;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Where orders live, and where outgoing commands are queued.
 * Production: JpaOrderStore (MySQL). Unit tests: an in-memory fake. OrderService can't tell the difference.
 */
public interface OrderStore {

    /** Remembers, durably, that we are about to place a hold for this order. Call BEFORE the ledger. */
    void beginHold(long orderId);

    /** The hold is settled one way or another (e.g. refused): nothing to clean up. */
    void forgetHold(long orderId);

    /** Holds that were begun before {@code before} and never turned into an order. */
    List<Long> abandonedHolds(Instant before);

    /**
     * After this returns true, insertWithCommand for that order fails.
     *
     * @return false if the order was saved in the meantime: its hold is in use and must NOT be released
     */
    boolean claimAbandonedHold(long orderId);

    /**
     * Saves a new order, queues its command for the engine and completes its hold, atomically: all or nothing.
     *
     * @throws OrderExceptions.HoldExpiredException if the hold was declared abandoned in the meantime
     */
    void insertWithCommand(OrderRecord order, OrderCommand command);

    /** Queues a command for the engine (e.g. a cancel). */
    void appendCommand(OrderCommand command);

    /** 0 if there are no orders yet. */
    long highestId();

    Optional<OrderRecord> findById(long id);

    /** The trader's latest orders, newest first. */
    List<OrderRecord> findRecent(String traderId);

    /** The trader's orders in one symbol that can still trade. */
    List<OrderRecord> findActive(String traderId, String symbol);

    /** Orders in one stock that could still trade at some moment between the two times. The newest 100. */
    List<OrderRecord> findAliveBetween(String traderId, String symbol, Instant from, Instant to);

    /** Replaces each order with change(order), all in one transaction. Unknown order IDs are ignored. */
    void update(Map<Long, UnaryOperator<OrderRecord>> changes);
}
