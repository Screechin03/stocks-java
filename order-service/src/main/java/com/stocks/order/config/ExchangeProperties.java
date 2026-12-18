package com.stocks.order.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Type-safe binding of the "exchange.*" keys in application.yml.
 * @Validated makes the app FAIL AT STARTUP if the config is invalid, instead of failing on the first order.
 *
 * @param instruments    tradable symbols, each with its daily price band (circuit limits)
 * @param tickSizePaise  prices must be a multiple of this (5 = ₹0.05)
 * @param maxQuantity    largest allowed order size (a basic "fat finger" check)
 * @param listingAgent   the login that may add instruments while the exchange runs
 */
@Validated
@ConfigurationProperties(prefix = "exchange")
public record ExchangeProperties(
        @NotEmpty Map<String, @Valid PriceBand> instruments,
        @Positive long tickSizePaise,
        @Positive long maxQuantity,
        @NotBlank String listingAgent) {

    /**
     * Orders priced outside [lower, upper] are rejected, like NSE's circuit limits.
     * The band also solves a ledger problem: a MARKET buy has no price, so how much cash do we hold?
     * Answer: quantity × upper band. It can never trade higher, because no sell above the band can exist.
     */
    public record PriceBand(@NotNull BigDecimal lower, @NotNull BigDecimal upper) {
    }
}
