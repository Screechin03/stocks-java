package com.stocks.order.config;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Set;

/**
 * Type-safe binding of the "exchange.*" keys in application.yml.
 * @Validated makes the app FAIL AT STARTUP if the config is invalid, instead of failing on the first order.
 *
 * @param symbols        tradable symbols
 * @param tickSizePaise  prices must be a multiple of this (5 = ₹0.05)
 * @param maxQuantity    largest allowed order size (a basic "fat finger" check)
 */
@Validated
@ConfigurationProperties(prefix = "exchange")
public record ExchangeProperties(
        @NotEmpty Set<String> symbols,
        @Positive long tickSizePaise,
        @Positive long maxQuantity) {
}
