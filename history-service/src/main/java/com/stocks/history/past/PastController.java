package com.stocks.history.past;

import com.stocks.history.past.TimeMachine.Film;
import com.stocks.history.past.TimeMachine.Step;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * The order book of any moment. It is the same for everybody: {@code mine} only says which orders to point out, and a
 * real exchange publishes its order numbers too. Whose they are is something only order-service knows.
 */
@RestController
class PastController {

    private static final int MOST_FRAMES = 120;
    private static final int MOST_ORDERS = 100;
    private static final Duration LONGEST = Duration.ofDays(7);

    private final TimeMachine machine;

    PastController(TimeMachine machine) {
        this.machine = machine;
    }

    @GetMapping("/api/past/{symbol}/film")
    ResponseEntity<Film> film(@PathVariable String symbol, @RequestParam Instant from, @RequestParam Instant to,
                              @RequestParam int frames, @RequestParam(defaultValue = "") Set<Long> mine) {
        require(frames >= 2 && frames <= MOST_FRAMES, "frames must be between 2 and " + MOST_FRAMES);
        require(from.isBefore(to), "from must be before to");
        require(Duration.between(from, to).compareTo(LONGEST) <= 0, "a film can be 7 days long at most");
        require(mine.size() <= MOST_ORDERS, "at most " + MOST_ORDERS + " of your orders");
        return cached(machine.film(symbol, from, to, frames, mine).orElse(null), to);
    }

    /** @param first,step,columns the layout of the film, so that the pictures fit together */
    @GetMapping("/api/past/{symbol}/steps")
    ResponseEntity<List<Step>> steps(@PathVariable String symbol, @RequestParam Instant at,
                                     @RequestParam(defaultValue = "20") int before, @RequestParam(defaultValue = "20") int after,
                                     @RequestParam long first, @RequestParam long step, @RequestParam int columns,
                                     @RequestParam(defaultValue = "") Set<Long> mine) {
        require(before >= 0 && before <= 50 && after >= 0 && after <= 50, "before and after must be between 0 and 50");
        require(step > 0 && columns >= 0 && columns <= Layout.MOST + 1, "that is not the layout of a film");
        require(mine.size() <= MOST_ORDERS, "at most " + MOST_ORDERS + " of your orders");
        return cached(machine.steps(symbol, at, before, after, new Layout(first, step, columns), mine).orElse(null),
                at.plus(Duration.ofMinutes(5)));
    }

    /** The past never changes, so a browser may keep it. The last seconds are not quite the past yet. */
    private static <T> ResponseEntity<T> cached(T body, Instant until) {
        if (body == null) {
            return ResponseEntity.notFound().build();
        }
        boolean over = until.isBefore(Instant.now().minusSeconds(10));
        return ResponseEntity.ok()
                .cacheControl(over ? CacheControl.maxAge(Duration.ofHours(1)).cachePrivate() : CacheControl.noStore())
                .body(body);
    }

    private static void require(boolean condition, String otherwise) {
        if (!condition) throw new IllegalArgumentException(otherwise);
    }

    @ExceptionHandler
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
