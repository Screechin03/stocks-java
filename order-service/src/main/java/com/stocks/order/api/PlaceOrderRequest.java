package com.stocks.order.api;

import com.stocks.contracts.OrderType;
import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.order.service.PlaceOrderCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * JSON body of POST /api/orders. Prices arrive as decimal rupees ("100.50"), never as floating point.
 *
 * Two layers of validation:
 *  - here, SHAPE rules via annotations (field present, positive...), checked by @Valid before the controller runs
 *  - in OrderService, BUSINESS rules (known symbol, tick size, limit needs a price...)
 */
public record PlaceOrderRequest(
        @NotBlank @Size(max = 20) String symbol,
        @NotNull Side side,
        Purpose purpose,            // missing = NORMAL
        @NotNull OrderType type,
        BigDecimal price,
        @Positive long quantity) {

    PlaceOrderCommand toCommand() {
        return new PlaceOrderCommand(symbol, side, type, price, quantity, purpose == null ? Purpose.NORMAL : purpose);
    }
}
