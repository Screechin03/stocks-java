package com.stocks.options.market;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Asks market-data for the last trade price once a second. Polling is the simplest thing that works here: one small
 * request a second, and every quote is at most a second behind. (Listening to the trade stream would be faster, and
 * would need its own way to learn the price after a restart.)
 */
@Component
class MarketDataSpot implements Spot {

    private static final Logger log = LoggerFactory.getLogger(MarketDataSpot.class);
    /** Older than this and we would rather not quote at all than quote a wrong price. */
    private static final Duration STALE = Duration.ofSeconds(30);

    private record Candle(long time, long close) {
    }

    private record Seen(long price, Instant at) {
    }

    private final RestClient market;
    private final Underlyings underlyings;
    private final Clock clock;
    private final Map<String, Seen> prices = new ConcurrentHashMap<>();

    MarketDataSpot(RestClient.Builder builder, Underlyings underlyings, Clock clock, @Value("${exchange.market}") String market) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.market = builder.clone().requestFactory(factory).baseUrl(market).build();
        this.underlyings = underlyings;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${options.spot-every-ms}")
    void poll() {
        for (String symbol : underlyings.underlyings().keySet()) {
            try {
                Candle[] last = market.get().uri("/api/market/{s}/candles?seconds=5&limit=1", symbol).retrieve().body(Candle[].class);
                if (last != null && last.length > 0) {
                    prices.put(symbol, new Seen(last[last.length - 1].close(), clock.instant()));
                }
            } catch (RestClientException e) {
                log.debug("no price for {} this time: {}", symbol, e.getMessage());
            }
        }
    }

    @Override
    public OptionalLong last(String underlying) {
        Seen seen = prices.get(underlying);
        return seen == null || seen.at().isBefore(clock.instant().minus(STALE)) ? OptionalLong.empty() : OptionalLong.of(seen.price());
    }
}
