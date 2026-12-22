package com.stocks.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.websocket;
import static org.springframework.web.servlet.function.RequestPredicates.path;

/**
 * The map of the outside world to our services. What is NOT here can't be reached from outside: the ledger's
 * /api/holds, /api/accounts/{owner}/deposits and /api/reconciliation are missing on purpose.
 * An allow-list like this fails safe: a forgotten route is a 404, not a data leak.
 */
@Configuration
public class Routes {

    @Bean
    RouterFunction<ServerResponse> auth(@Value("${routes.auth}") String target) {
        return proxy("auth", path("/auth/**"), target);
    }

    @Bean
    RouterFunction<ServerResponse> orders(@Value("${routes.orders}") String target) {
        return proxy("orders", path("/api/orders/**").or(path("/api/triggers/**")).or(path("/api/instruments"))
                .or(path("/api/speed")), target);
    }

    @Bean
    RouterFunction<ServerResponse> me(@Value("${routes.ledger}") String target) {
        return proxy("me", path("/api/me/**"), target);
    }

    @Bean
    RouterFunction<ServerResponse> history(@Value("${routes.history}") String target) {
        return proxy("history", path("/api/history/**").or(path("/api/past/**")), target);
    }

    @Bean
    RouterFunction<ServerResponse> strategies(@Value("${routes.strategies}") String target) {
        return proxy("strategies", path("/api/strategies/**").or(path("/api/backtests/**")), target);
    }

    @Bean
    RouterFunction<ServerResponse> options(@Value("${routes.options}") String target) {
        return proxy("options", path("/api/options/**"), target);
    }

    @Bean
    RouterFunction<ServerResponse> agents(@Value("${routes.agents}") String target) {
        return proxy("agents", path("/api/agents/**"), target);
    }

    @Bean
    RouterFunction<ServerResponse> market(@Value("${routes.market}") String target) {
        return proxy("market", path("/api/market/**"), target);
    }

    @Bean
    RouterFunction<ServerResponse> sandbox(@Value("${routes.simulator}") String target) {
        return proxy("sandbox", path("/api/sandbox/**").or(path("/api/listings")), target);
    }

    @Bean
    RouterFunction<ServerResponse> marketStream(@Value("${routes.market}") String target) {
        return route("market-stream")
                .route(path("/ws/market"), websocket())
                .before(uri(target.replaceFirst("^http", "ws")))
                .build();
    }

    private static RouterFunction<ServerResponse> proxy(String id, RequestPredicate when, String target) {
        return route(id).route(when, http()).before(uri(target)).build();
    }
}
