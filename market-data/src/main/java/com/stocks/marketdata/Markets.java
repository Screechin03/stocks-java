package com.stocks.marketdata;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** No list of symbols to configure: whatever trades is a market. A new instrument appears here with its first trade. */
@Component
class Markets {

    private final Map<String, SymbolMarket> bySymbol = new ConcurrentHashMap<>();

    SymbolMarket findOrCreate(String symbol) {
        return bySymbol.computeIfAbsent(symbol, SymbolMarket::new);
    }

    Optional<SymbolMarket> find(String symbol) {
        return Optional.ofNullable(bySymbol.get(symbol));
    }

    Collection<String> symbols() {
        return bySymbol.keySet();
    }

    Collection<SymbolMarket> all() {
        return bySymbol.values();
    }
}
