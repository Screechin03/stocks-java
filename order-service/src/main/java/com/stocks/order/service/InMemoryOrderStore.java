package com.stocks.order.service;

import com.stocks.order.domain.OrderRecord;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * Written by the engine thread, read by Tomcat request threads, so it must be thread-safe.
 * ConcurrentHashMap.computeIfPresent runs the change atomically for that key, and OrderRecord is immutable,
 * so readers always see either the old record or the new one, never a mix.
 *
 * Data is lost on restart. That is acceptable for Phase 2 only.
 */
@Repository
public class InMemoryOrderStore implements OrderStore {

    private final Map<Long, OrderRecord> orders = new ConcurrentHashMap<>();

    @Override
    public void save(OrderRecord order) {
        orders.put(order.id(), order);
    }

    @Override
    public Optional<OrderRecord> findById(long id) {
        return Optional.ofNullable(orders.get(id));
    }

    @Override
    public Optional<OrderRecord> update(long id, UnaryOperator<OrderRecord> change) {
        return Optional.ofNullable(orders.computeIfPresent(id, (k, current) -> change.apply(current)));
    }
}
