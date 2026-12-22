package com.stocks.agent.coach;

import com.stocks.agent.exchange.Exchange.Deal;
import com.stocks.agent.exchange.Exchange.Order;
import com.stocks.agent.exchange.Exchange.Strategy;
import com.stocks.agent.exchange.Exchange.Trade;
import com.stocks.agent.exchange.Exchange.Trigger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

/** Small builders for activity, a profile kept in a map, and an executor that runs at once. */
final class Fakes {

    static Instant at(long minute) {
        return Instant.parse("2026-12-22T09:00:00Z").plusSeconds(minute * 60);
    }

    static Order order(long minute, String symbol, String side, String purpose, String type, long filled, String status) {
        return new Order(minute, symbol, side, purpose, type, 10, filled, status, at(minute));
    }

    static Trade trade(long minute, String symbol, String side, long quantity, long price) {
        return new Trade(minute, symbol, side, quantity, price, at(minute));
    }

    static Activity activity(List<Order> orders, List<Trade> trades) {
        return new Activity(orders, trades, List.<Trigger>of(), List.<Deal>of(), List.<Strategy>of());
    }

    static final class Store implements SkillStore {
        final Map<String, Map<String, Row>> rows = new HashMap<>();
        int saves;

        public List<Row> of(String user) {
            return new ArrayList<>(rows.getOrDefault(user, Map.of()).values());
        }

        public void save(String user, Row row) {
            saves++;
            rows.computeIfAbsent(user, u -> new HashMap<>()).put(row.id(), row);
        }

        public void delete(String user, String id) {
            rows.getOrDefault(user, new HashMap<>()).remove(id);
        }
    }

    static final class Inline extends AbstractExecutorService {
        public void shutdown() { }
        public List<Runnable> shutdownNow() { return List.of(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return false; }
        public boolean awaitTermination(long t, TimeUnit u) { return true; }
        public void execute(Runnable r) { r.run(); }
    }

    private Fakes() {
    }
}
