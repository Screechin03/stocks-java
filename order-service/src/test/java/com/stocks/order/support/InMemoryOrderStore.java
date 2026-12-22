package com.stocks.order.support;

import com.stocks.contracts.OrderCommand;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.service.OrderStore;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

/**
 * Test fake for OrderStore. Phase 2's production store, now demoted to the test folder: production uses MySQL,
 * unit tests use this so they run in milliseconds with no Docker.
 */
public class InMemoryOrderStore implements OrderStore {

    private final Map<Long, OrderRecord> orders = new ConcurrentHashMap<>();
    public final List<OrderCommand> outbox = new CopyOnWriteArrayList<>();
    public final Map<Long, Instant> intents = new HashMap<>();
    public boolean failWrites;

    @Override
    public long highestId() {
        return orders.keySet().stream().mapToLong(Long::longValue).max().orElse(0);
    }

    @Override
    public void beginHold(long orderId) {
        intents.put(orderId, Instant.EPOCH);
    }

    @Override
    public void forgetHold(long orderId) {
        intents.remove(orderId);
    }

    @Override
    public List<Long> abandonedHolds(Instant before) {
        return intents.entrySet().stream().filter(e -> e.getValue().isBefore(before)).map(Map.Entry::getKey).toList();
    }

    @Override
    public boolean claimAbandonedHold(long orderId) {
        return intents.containsKey(orderId);
    }

    @Override
    public void insertWithCommand(OrderRecord order, OrderCommand command) {
        if (failWrites) throw new IllegalStateException("database down");
        if (intents.remove(order.id()) == null) throw new IllegalStateException("hold not begun");
        orders.put(order.id(), order);
        outbox.add(command);
    }

    @Override
    public void appendCommand(OrderCommand command) {
        outbox.add(command);
    }

    @Override
    public Optional<OrderRecord> findById(long id) {
        return Optional.ofNullable(orders.get(id));
    }

    @Override
    public List<OrderRecord> findRecent(String traderId) {
        return orders.values().stream().filter(o -> o.traderId().equals(traderId)).toList();
    }

    @Override
    public List<OrderRecord> findAliveBetween(String traderId, String symbol, Instant from, Instant to) {
        return findRecent(traderId).stream().filter(o -> o.symbol().equals(symbol) && !o.createdAt().isAfter(to)
                && (o.isActive() || !o.updatedAt().isBefore(from))).toList();
    }

    @Override
    public List<OrderRecord> findActive(String traderId, String symbol) {
        return findRecent(traderId).stream().filter(o -> o.symbol().equals(symbol) && o.isActive()).toList();
    }

    @Override
    public void update(Map<Long, UnaryOperator<OrderRecord>> changes) {
        changes.forEach((id, change) -> orders.computeIfPresent(id, (k, current) -> change.apply(current)));
    }

    public void save(OrderRecord order) {
        orders.put(order.id(), order);
    }
}
