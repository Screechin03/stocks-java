package com.stocks.marketdata;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
class Markets {

    private final Map<String, SymbolMarket> bySymbol = new LinkedHashMap<>();

    Markets(@Value("${market.symbols}") List<String> symbols) {
        symbols.forEach(s -> bySymbol.put(s, new SymbolMarket(s)));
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
