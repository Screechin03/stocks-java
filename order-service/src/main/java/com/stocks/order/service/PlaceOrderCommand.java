package com.stocks.order.service;

import com.stocks.contracts.OrderType;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;

import java.math.BigDecimal;

/**
 * What the service needs to place an order. Separate from the HTTP request class on purpose:
 * the service shouldn't know about HTTP, so the same method can later be called from a Kafka consumer or a CLI.
 *
 * @param price   rupees, null for MARKET orders
 * @param purpose with your own shares, or with borrowed ones
 */
public record PlaceOrderCommand(String symbol, Side side, OrderType type, BigDecimal price, long quantity, Purpose purpose) {

    public PlaceOrderCommand(String symbol, Side side, OrderType type, BigDecimal price, long quantity) {
        this(symbol, side, type, price, quantity, Purpose.NORMAL);
    }
}
