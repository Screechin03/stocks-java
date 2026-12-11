package com.stocks.order.api;

import com.stocks.order.domain.OrderRecord;
import com.stocks.order.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * HTTP in, HTTP out. A controller should be thin: translate the request, call the service, translate the result.
 *
 * The order book view moved to engine-service in Phase 3 (the engine owns the books now).
 *
 * X-Trader-Id: for now the client sends it. In Phase 5 the API gateway verifies the JWT and sets this header
 * itself, and the order service stops being reachable directly from outside.
 */
@RestController
@RequestMapping("/api")
public class OrderController {

    static final String TRADER_HEADER = "X-Trader-Id";

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    /** 202 Accepted, not 201 Created: the order is accepted for processing, but not yet matched. */
    @PostMapping("/orders")
    public ResponseEntity<OrderResponse> place(@RequestHeader(TRADER_HEADER) String traderId,
                                               @Valid @RequestBody PlaceOrderRequest request) {
        OrderRecord order = orders.place(traderId, request.toCommand());
        return ResponseEntity.accepted()
                .location(URI.create("/api/orders/" + order.id()))
                .body(OrderResponse.from(order));
    }

    @GetMapping("/orders/{id}")
    public OrderResponse get(@RequestHeader(TRADER_HEADER) String traderId, @PathVariable long id) {
        return OrderResponse.from(orders.get(traderId, id));
    }

    @DeleteMapping("/orders/{id}")
    public ResponseEntity<OrderResponse> cancel(@RequestHeader(TRADER_HEADER) String traderId,
                                                @PathVariable long id) {
        return ResponseEntity.accepted().body(OrderResponse.from(orders.requestCancel(traderId, id)));
    }
}
