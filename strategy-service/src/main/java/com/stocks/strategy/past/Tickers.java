package com.stocks.strategy.past;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/** Our four house stocks move on their own, but they are named after real companies, and those have a real past. */
@ConfigurationProperties("past")
public record Tickers(String url, Map<String, String> tickers) {
}
