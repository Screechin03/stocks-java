package com.stocks.order.api;

import com.stocks.order.domain.OrderRecord;
import com.stocks.order.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.List;

/**
 * HTTP in, HTTP out. A controller should be thin: translate the request, call the service, translate the result.
 *
 * The order book view moved to engine-service in Phase 3 (the engine owns the books now).
 *
 * Who is the trader? The subject of the verified JWT, injected with @AuthenticationPrincipal. Never anything the
 * client can simply type in (Phases 2-4 used an X-Trader-Id header: anyone could be anyone).
 */
@RestController
@RequestMapping("/api")
public class OrderController {

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    /** 202 Accepted, not 201 Created: the order is accepted for processing, but not yet matched. */
    @PostMapping("/orders")
    public ResponseEntity<OrderResponse> place(@AuthenticationPrincipal Jwt jwt,
                                               @Valid @RequestBody PlaceOrderRequest request) {
        OrderRecord order = orders.place(jwt.getSubject(), request.toCommand());
        return ResponseEntity.accepted()
                .location(URI.create("/api/orders/" + order.id()))
                .body(OrderResponse.from(order));
    }

    /** Your 50 latest orders, or with ?activeIn=TCS all your orders in TCS that can still trade. */
    @GetMapping("/orders")
    public List<OrderResponse> list(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(required = false) String activeIn) {
        List<OrderRecord> found = activeIn == null
                ? orders.recent(jwt.getSubject())
                : orders.active(jwt.getSubject(), activeIn);
        return found.stream().map(OrderResponse::from).toList();
    }

    /** Your orders in one stock that were waiting at some moment of that time. For looking back at the order book. */
    @GetMapping(value = "/orders", params = {"symbol", "from", "to"})
    public List<OrderResponse> aliveBetween(@AuthenticationPrincipal Jwt jwt, @RequestParam String symbol,
                                            @RequestParam Instant from, @RequestParam Instant to) {
        return orders.aliveBetween(jwt.getSubject(), symbol, from, to).stream().map(OrderResponse::from).toList();
    }

    @GetMapping("/orders/{id}")
    public OrderResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return OrderResponse.from(orders.get(jwt.getSubject(), id));
    }

    @DeleteMapping("/orders/{id}")
    public ResponseEntity<OrderResponse> cancel(@AuthenticationPrincipal Jwt jwt,
                                                @PathVariable long id) {
        return ResponseEntity.accepted().body(OrderResponse.from(orders.requestCancel(jwt.getSubject(), id)));
    }
}
