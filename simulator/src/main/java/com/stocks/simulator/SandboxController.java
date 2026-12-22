package com.stocks.simulator;

import com.stocks.simulator.MarketSimulator.Market;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * "Drag the price": changes what the market maker believes, nothing else. The price then moves because of real orders
 * and real trades in the engine, and it takes every player's resting orders on the way with it.
 * There is one market, shared by everyone who plays.
 */
@RestController
@RequestMapping("/api/sandbox")
class SandboxController {

    private final MarketSimulator simulator;

    SandboxController(MarketSimulator simulator) {
        this.simulator = simulator;
    }

    /** Prices in paise. */
    record Target(String symbol, long price) {
    }

    record Push(long price) {
    }

    /** follows = a real market: its dials can't be changed. */
    record Settings(String symbol, long target, boolean follows, Dials dials) {
    }

    record Shock(double percent) {
    }

    @GetMapping("/{symbol}/dials")
    ResponseEntity<Settings> dials(@PathVariable String symbol) {
        return ResponseEntity.of(simulator.find(symbol).map(SandboxController::settings));
    }

    /** Shared by everyone who plays, like the price. */
    @PutMapping("/{symbol}/dials")
    ResponseEntity<?> setDials(@PathVariable String symbol, @RequestBody Dials dials) {
        return change(symbol, m -> m.fair().setDials(dials));
    }

    /** -20 to 20 percent at once. */
    @PostMapping("/{symbol}/shock")
    ResponseEntity<?> shock(@PathVariable String symbol, @RequestBody Shock shock) {
        if (!(Math.abs(shock.percent()) <= 20) || shock.percent() == 0) {
            return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "A shock is between -20 and 20 percent, and not 0."));
        }
        return change(symbol, m -> m.fair().jump(shock.percent() / 100));
    }

    private ResponseEntity<?> change(String symbol, java.util.function.Consumer<Market> change) {
        if (simulator.find(symbol).filter(m -> m.fair().follows()).isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    symbol + " follows the real market. Its behaviour comes from there."));
        }
        return ResponseEntity.of(simulator.find(symbol).map(m -> {
            change.accept(m);
            return settings(m);
        }));
    }

    private static Settings settings(Market m) {
        return new Settings(m.instrument().symbol(), m.fair().target(), m.fair().follows(), m.fair().dials());
    }

    /** Dials out of range. Jackson wraps the record's own exception, so look for it among the causes. */
    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ProblemDetail> outOfRange(Exception e) {
        Throwable cause = e;
        while (!(cause instanceof IllegalArgumentException) && cause.getCause() != null) cause = cause.getCause();
        String detail = cause instanceof IllegalArgumentException ? cause.getMessage() : "That is not a setting I understand.";
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail));
    }

    @GetMapping
    List<Target> targets() {
        return simulator.all().stream().map(SandboxController::view).toList();
    }

    @PostMapping("/{symbol}")
    ResponseEntity<?> push(@PathVariable String symbol, @RequestBody Push push) {
        if (simulator.find(symbol).filter(m -> m.fair().follows()).isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    symbol + " follows the real market. Nobody can push that one."));
        }
        return ResponseEntity.of(simulator.find(symbol).map(m -> {
            m.fair().setTarget(push.price());
            return view(m);
        }));
    }

    private static Target view(Market m) {
        return new Target(m.instrument().symbol(), m.fair().target());
    }
}
