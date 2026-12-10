package com.stocks.order.service;

import com.stocks.order.domain.OrderRecord;

import java.util.Optional;
import java.util.function.UnaryOperator;

/** Where order state lives. In-memory today; Phase 4 adds a MySQL implementation behind the same interface. */
public interface OrderStore {

    void save(OrderRecord order);

    Optional<OrderRecord> findById(long id);

    /** Atomically replaces the order with change(order). Returns the new value, or empty if the order is unknown. */
    Optional<OrderRecord> update(long id, UnaryOperator<OrderRecord> change);
}
