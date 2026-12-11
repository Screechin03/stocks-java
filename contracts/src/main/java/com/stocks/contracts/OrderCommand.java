package com.stocks.contracts;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * A message on the "orders" topic: an instruction the engine must carry out, in order.
 *
 * The JSON carries a "command" field ("NEW" or "CANCEL") so the consumer knows which record to build.
 * We use short logical names, NOT Java class names: renaming a class must never break the wire format.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "command")
@JsonSubTypes({
        @JsonSubTypes.Type(value = OrderCommand.NewOrder.class, name = "NEW"),
        @JsonSubTypes.Type(value = OrderCommand.CancelOrder.class, name = "CANCEL")
})
public sealed interface OrderCommand {

    long orderId();

    String symbol();

    /** @param pricePaise 0 for MARKET orders */
    record NewOrder(long orderId, String symbol, Side side, OrderType type, long pricePaise, long quantity)
            implements OrderCommand {
    }

    record CancelOrder(long orderId, String symbol) implements OrderCommand {
    }
}
