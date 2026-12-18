package com.stocks.order.api;

import com.stocks.order.config.ExchangeProperties;
import com.stocks.order.domain.Money;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** What can be traded, and within which limits. Public. Prices in paise. */
@RestController
public class InstrumentController {

    private final ExchangeProperties exchange;

    public InstrumentController(ExchangeProperties exchange) {
        this.exchange = exchange;
    }

    public record Instrument(String symbol, long lower, long upper, long tickSize) {
    }

    @GetMapping("/api/instruments")
    public List<Instrument> instruments() {
        return exchange.instruments().entrySet().stream()
                .map(e -> new Instrument(e.getKey(), Money.toPaise(e.getValue().lower()),
                        Money.toPaise(e.getValue().upper()), exchange.tickSizePaise()))
                .toList();
    }
}
