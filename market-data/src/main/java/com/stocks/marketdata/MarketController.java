package com.stocks.marketdata;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** History over plain HTTP; live updates over the WebSocket. Prices in paise. */
@RestController
class MarketController {

    private final Markets markets;

    MarketController(Markets markets) {
        this.markets = markets;
    }

    @GetMapping("/api/market/{symbol}/candles")
    ResponseEntity<List<Candle>> candles(@PathVariable String symbol,
                                         @RequestParam(defaultValue = "5") int seconds,
                                         @RequestParam(defaultValue = "200") int limit) {
        if (seconds < SymbolMarket.BASE_SECONDS || seconds % SymbolMarket.BASE_SECONDS != 0 || seconds > 3600
                || limit < 1 || limit > 1000) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.of(markets.find(symbol).map(m -> m.candles(seconds, limit)));
    }
}
