package com.stocks.marketdata;

import com.stocks.marketdata.SymbolMarket.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

/**
 * Samples the engine's order books 5 times per second. Polling sounds crude, but a person can't see more than a few
 * updates per second, and sampling puts a hard limit on the work no matter how busy the engine gets.
 */
@Component
class BookPoller {

    private static final Logger log = LoggerFactory.getLogger(BookPoller.class);

    record EngineBook(List<Level> bids, List<Level> asks) {
    }

    private final Markets markets;
    private final RestClient engine;
    private boolean engineUp = true;

    BookPoller(Markets markets, RestClient.Builder builder, @Value("${market.engine-url}") String engineUrl) {
        this.markets = markets;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build());
        factory.setReadTimeout(Duration.ofSeconds(1));
        this.engine = builder.baseUrl(engineUrl).requestFactory(factory).build();
    }

    @Scheduled(fixedDelayString = "${market.frame-interval-ms}")
    void poll() {
        try {
            for (String symbol : markets.symbols()) {
                EngineBook book = engine.get().uri("/api/books/{s}", symbol)
                        .exchange((req, res) -> res.getStatusCode().is2xxSuccessful() ? res.bodyTo(EngineBook.class) : null);
                if (book != null) {
                    markets.find(symbol).orElseThrow().onBook(book.bids(), book.asks());
                }
            }
            if (!engineUp) log.info("engine is back");
            engineUp = true;
        } catch (RestClientException e) {
            if (engineUp) log.warn("engine unreachable, books are stale: {}", e.getMessage()); // once, not 5x a second
            engineUp = false;
        }
    }
}
