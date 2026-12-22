package com.stocks.engineservice;

import com.stocks.replay.BookSnapshot;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Latest snapshot per symbol, written by consumer threads and read by HTTP threads.
 *
 * In Phase 2 a depth request was queued onto the engine thread. Kafka consumer threads have no such queue,
 * so instead the owning thread PUBLISHES an immutable snapshot after every command, and readers just grab the
 * latest one. That is "safe publication": ConcurrentHashMap guarantees a reader sees a fully built object.
 * (Phase 6 moves this idea to Redis so many market-data servers can read it.)
 */
@Component
public class BookSnapshots {

    private final Map<String, BookSnapshot> latest = new ConcurrentHashMap<>();

    void put(BookSnapshot snapshot) {
        latest.put(snapshot.symbol(), snapshot);
    }

    void removeAll(Collection<String> symbols) {
        symbols.forEach(latest::remove);
    }

    public Optional<BookSnapshot> get(String symbol) {
        return Optional.ofNullable(latest.get(symbol));
    }
}
