package com.stocks.engineservice;

import com.stocks.replay.BookSnapshot;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * Read-only debug view of the books this instance owns. Prices in paise.
 * Not for traders: in Phase 6 the market-data service serves the book to browsers.
 */
@RestController
public class BookController {

    private final BookSnapshots snapshots;

    public BookController(BookSnapshots snapshots) {
        this.snapshots = snapshots;
    }

    @GetMapping("/api/books/{symbol}")
    public ResponseEntity<BookSnapshot> book(@PathVariable String symbol) {
        return ResponseEntity.of(snapshots.get(symbol.toUpperCase(Locale.ROOT)));
    }
}
