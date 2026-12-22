package com.stocks.options.market;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/** @param underlyings symbol -> strike step in paise. Only these have options. */
@ConfigurationProperties("options")
public record Underlyings(Map<String, Long> underlyings) {

    public boolean has(String symbol) {
        return underlyings.containsKey(symbol);
    }

    public long step(String symbol) {
        return underlyings.get(symbol);
    }
}
