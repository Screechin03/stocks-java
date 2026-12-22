package com.stocks.order.api;

import com.stocks.order.metrics.OrderJourney;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** How fast is the exchange right now? Numbers about the whole system, nothing about any single trader. */
@RestController
public class SpeedController {

    private final OrderJourney journey;

    public SpeedController(OrderJourney journey) {
        this.journey = journey;
    }

    @GetMapping("/api/speed")
    public OrderJourney.Report speed(@RequestParam(defaultValue = "60") @Min(10) @Max(60) int seconds) {
        return journey.report(seconds);
    }
}
