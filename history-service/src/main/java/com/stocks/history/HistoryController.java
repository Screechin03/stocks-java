package com.stocks.history;

import com.stocks.contracts.Side;
import com.stocks.history.FillStore.Cursor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * The trader comes from the verified token, never from the URL.
 *
 * EVENTUALLY CONSISTENT: a trade shows up here a moment after it settled (ledger → Kafka → Cassandra). For "what do I
 * own right now" ask the ledger; this is for looking back.
 */
@RestController
class HistoryController {

    private final FillStore store;

    HistoryController(FillStore store) {
        this.store = store;
    }

    record Trade(String tradeId, long orderId, String symbol, Side side, long quantity, long pricePaise, Instant at) {
    }

    record Trades(List<Trade> trades, String next) {
    }

    @GetMapping("/api/history/trades")
    Trades trades(@AuthenticationPrincipal Jwt jwt,
                  @RequestParam(required = false) String symbol,
                  @RequestParam(required = false) String before,
                  @RequestParam(defaultValue = "20") int limit) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        FillStore.Page page = store.page(jwt.getSubject(), symbol == null ? FillStore.ALL : symbol,
                before == null ? Cursor.NEWEST : Cursor.parse(before), limit);
        return new Trades(page.fills().stream().map(f -> new Trade(f.tradeId(), f.orderId(), f.symbol(), f.side(),
                f.quantity(), f.pricePaise(), f.at())).toList(), page.next());
    }

    @ExceptionHandler
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
