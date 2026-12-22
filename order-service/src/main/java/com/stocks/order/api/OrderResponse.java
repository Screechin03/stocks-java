package com.stocks.order.api;

import com.stocks.contracts.OrderType;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.order.domain.Money;
import com.stocks.order.domain.OrderRecord;
import com.stocks.order.domain.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;

/** What clients see. A separate class from OrderRecord so internal fields (traderId) never leak by accident. */
public record OrderResponse(
        long id,
        String symbol,
        Side side,
        Purpose purpose,
        OrderType type,
        BigDecimal price,
        long quantity,
        long filledQuantity,
        OrderStatus status,
        String rejectReason,
        Instant createdAt,
        Instant updatedAt) {

    static OrderResponse from(OrderRecord o) {
        BigDecimal price = o.type() == OrderType.MARKET ? null : Money.toRupees(o.pricePaise());
        return new OrderResponse(o.id(), o.symbol(), o.side(), o.purpose(), o.type(), price, o.quantity(), o.filledQuantity(),
                o.status(), o.rejectReason(), o.createdAt(), o.updatedAt());
    }
}
