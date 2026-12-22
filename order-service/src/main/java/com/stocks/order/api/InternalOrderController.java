package com.stocks.order.api;

import com.stocks.contracts.Side;
import com.stocks.order.service.OrderService;
import com.stocks.order.service.OrdersOnBehalf;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * For our own services only, and here the caller DOES say who the trader is. That is safe for one reason: the gateway
 * has no route to /internal, and this port only listens on 127.0.0.1. Like the ledger's internal API, a real
 * deployment would add a second lock: mutual TLS, or tokens for services (OAuth2 client credentials).
 */
@RestController
@RequestMapping("/internal/orders")
class InternalOrderController {

    private final OrdersOnBehalf onBehalf;
    private final OrderService orders;

    InternalOrderController(OrdersOnBehalf onBehalf, OrderService orders) {
        this.onBehalf = onBehalf;
        this.orders = orders;
    }

    record Request(@NotBlank @Size(max = 64) String requestId, @NotBlank String trader, @NotBlank String symbol,
                   @NotNull Side side, @Positive long quantity) {
    }

    @PostMapping
    OrderResponse place(@Valid @RequestBody Request r) {
        return OrderResponse.from(onBehalf.place(r.requestId(), r.trader(), r.symbol(), r.side(), r.quantity()));
    }

    @GetMapping("/{trader}/{id}")
    OrderResponse get(@PathVariable String trader, @PathVariable long id) {
        return OrderResponse.from(orders.get(trader, id));
    }
}
