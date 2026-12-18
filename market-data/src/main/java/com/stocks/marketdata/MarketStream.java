package com.stocks.marketdata;

import com.stocks.marketdata.SymbolMarket.Quote;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator.OverflowStrategy;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pushes one frame per interval to every connected browser.
 *
 * CONFLATION: if 500 trades happen between two frames, the client gets ONE message with the latest state. What we
 * drop are intermediate prices nobody could have seen.
 *
 * SLOW CLIENTS: each session has a small send buffer. If a phone on bad wifi can't keep up, its oldest frames are
 * dropped; it never slows down the others, and never fills our memory.
 */
@Component
class MarketStream extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(MarketStream.class);

    private final Markets markets;
    private final JsonMapper json;
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    MarketStream(Markets markets, JsonMapper json) {
        this.markets = markets;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, 2_000, 256 * 1024, OverflowStrategy.DROP);
        send(session, frame(markets.all().stream().map(SymbolMarket::snapshot).toList()));
        sessions.put(raw.getId(), session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
    }

    @Scheduled(fixedRateString = "${market.frame-interval-ms}")
    void broadcast() {
        List<Quote> changes = markets.all().stream().map(SymbolMarket::takeChanges).filter(Objects::nonNull).toList();
        if (changes.isEmpty() || sessions.isEmpty()) {
            return;
        }
        TextMessage frame = frame(changes); // serialised once, sent to everyone
        sessions.values().forEach(s -> send(s, frame));
    }

    private TextMessage frame(List<Quote> quotes) {
        return new TextMessage(json.writeValueAsString(Map.of("quotes", quotes)));
    }

    private void send(WebSocketSession session, TextMessage frame) {
        try {
            session.sendMessage(frame);
        } catch (Exception e) {
            log.debug("dropping session {}: {}", session.getId(), e.getMessage());
            sessions.remove(session.getId());
        }
    }

    @Configuration
    @EnableWebSocket
    static class Config implements WebSocketConfigurer {

        private final MarketStream stream;

        Config(MarketStream stream) {
            this.stream = stream;
        }

        /** Any origin, because only the gateway can reach us, and the gateway checks the browser's origin. */
        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
            registry.addHandler(stream, "/ws/market").setAllowedOriginPatterns("*");
        }
    }
}
