package com.stocks.order.service;

import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.persistence.OrderRequests;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Orders that another service of ours places for a trader who isn't there right now (a live strategy).
 * Such a caller retries on its own, so "exactly one order per request" has to be guaranteed here.
 */
@Service
public class OrdersOnBehalf {

    private final OrderService orders;
    private final OrderRequests requests;
    private final OrderIdGenerator ids;

    public OrdersOnBehalf(OrderService orders, OrderRequests requests, OrderIdGenerator ids) {
        this.orders = orders;
        this.requests = requests;
        this.ids = ids;
    }

    public OrderRecord place(String requestId, String traderId, String symbol, Side side, long quantity) {
        Optional<Long> earlier = requests.orderOf(requestId); // the normal retry: no need to reserve money first
        if (earlier.isPresent()) {
            return orders.get(traderId, earlier.get());
        }
        try {
            return orders.place(traderId, new PlaceOrderCommand(symbol, side, OrderType.MARKET, null, quantity),
                    ids.next(), (order, command) -> requests.save(requestId, order, command));
        } catch (DuplicateKeyException lostTheRace) { // our hold is an abandoned one now: HoldSweeper gives it back
            return orders.get(traderId, requests.orderOf(requestId).orElseThrow());
        }
    }
}
