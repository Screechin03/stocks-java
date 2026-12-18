package com.stocks.simulator;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

@ConfigurationProperties("simulator")
public record SimulatorProperties(String authUrl, String ordersUrl, String ledgerUrl, String botPassword,
                                  Map<String, Long> startPrices) {
}
