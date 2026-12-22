package com.stocks.agent.coach;

import com.stocks.agent.exchange.Exchange;
import com.stocks.agent.exchange.Exchange.Deal;
import com.stocks.agent.exchange.Exchange.Order;
import com.stocks.agent.exchange.Exchange.Strategy;
import com.stocks.agent.exchange.Exchange.Trade;
import com.stocks.agent.exchange.Exchange.Trigger;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything a learner did that a skill can count, read from the exchange with their own token. Never from the
 * browser: a profile the browser could write would only say what the browser claimed.
 */
public record Activity(List<Order> orders, List<Trade> trades, List<Trigger> triggers, List<Deal> deals, List<Strategy> strategies) {

    /** A position opened and closed again, first in first out. gain: as a fraction of what was put in. */
    public record Trip(String symbol, boolean longTrip, long quantity, Instant openedAt, Instant closedAt, long pnlPaise, double gain) {
    }

    private static final int TRADE_PAGES = 5; // the newest 500 trades: enough for any skill's count

    public static Activity of(Exchange exchange, String token) {
        List<Trade> trades = new ArrayList<>();
        String next = null;
        for (int page = 0; page < TRADE_PAGES; page++) {
            Exchange.TradePage p = exchange.trades(token, next, 100);
            if (p == null || p.trades() == null) break;
            trades.addAll(p.trades());
            next = p.next();
            if (next == null) break;
        }
        List<Deal> deals;
        List<Strategy> strategies;
        try { // options and strategies are separate services: one being down must not hide the rest of the profile
            var mine = exchange.myOptions(token);
            deals = mine == null || mine.deals() == null ? List.of() : mine.deals();
        } catch (RuntimeException e) {
            deals = List.of();
        }
        try {
            strategies = exchange.strategies(token);
        } catch (RuntimeException e) {
            strategies = List.of();
        }
        return new Activity(nn(exchange.orders(token)), trades, nn(exchange.triggers(token)), nn(deals), nn(strategies));
    }

    private static <T> List<T> nn(List<T> list) {
        return list == null ? List.of() : list;
    }

    /** Round trips, as the Analytics page counts them: a sell closes the oldest open buy, a buy the oldest short. */
    public List<Trip> trips() {
        record Lot(boolean longLot, long[] quantity, long price, Instant at) {
        }
        List<Trip> trips = new ArrayList<>();
        Map<String, Deque<Lot>> open = new HashMap<>();
        List<Trade> inOrder = trades.stream().sorted(Comparator.comparing(Trade::at)).toList();
        for (Trade t : inOrder) {
            Deque<Lot> lots = open.computeIfAbsent(t.symbol(), s -> new ArrayDeque<>());
            boolean buy = "BUY".equals(t.side());
            long left = t.quantity();
            while (left > 0 && !lots.isEmpty() && lots.peekFirst().longLot() == !buy) {
                Lot lot = lots.peekFirst();
                long n = Math.min(left, lot.quantity()[0]);
                long pnl = (lot.longLot() ? t.pricePaise() - lot.price() : lot.price() - t.pricePaise()) * n;
                trips.add(new Trip(t.symbol(), lot.longLot(), n, lot.at(), t.at(), pnl, pnl / (double) (lot.price() * n)));
                lot.quantity()[0] -= n;
                left -= n;
                if (lot.quantity()[0] == 0) lots.pollFirst();
            }
            if (left > 0) lots.addLast(new Lot(buy, new long[]{left}, t.pricePaise(), t.at()));
        }
        return trips;
    }
}
