package com.stocks.order.api;

import com.stocks.engine.PriceLevel;
import com.stocks.order.domain.Money;
import com.stocks.order.matching.BookDepth;

import java.math.BigDecimal;
import java.util.List;

public record BookDepthResponse(String symbol, List<Level> bids, List<Level> asks) {

    public record Level(BigDecimal price, long quantity, int orders) {
        static Level from(PriceLevel p) {
            return new Level(Money.toRupees(p.price()), p.quantity(), p.orderCount());
        }
    }

    static BookDepthResponse from(BookDepth d) {
        return new BookDepthResponse(d.symbol(),
                d.bids().stream().map(Level::from).toList(),
                d.asks().stream().map(Level::from).toList());
    }
}
