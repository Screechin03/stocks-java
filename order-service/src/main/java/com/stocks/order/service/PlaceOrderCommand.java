package com.stocks.order.service;

import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;

import java.math.BigDecimal;

/**
 * What the service needs to place an order. Separate from the HTTP request class on purpose:
 * the service shouldn't know about HTTP, so the same method can later be called from a Kafka consumer or a CLI.
 *
 * @param price rupees, null for MARKET orders
 */
public record PlaceOrderCommand(String symbol, Side side, OrderType type, BigDecimal price, long quantity) {
}
