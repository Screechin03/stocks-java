package com.stocks.simulator;

import com.stocks.simulator.MarketSimulator.Market;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
