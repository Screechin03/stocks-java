package com.stocks.order.ledger;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * We build the breaker in code to see every knob. The resilience4j Spring Boot starter offers the same thing as a
 * @CircuitBreaker annotation, which works through a proxy, with the same self-invocation trap as @Transactional.
 */
@Configuration
public class LedgerBreakerConfig {

    private static final Logger log = LoggerFactory.getLogger(LedgerBreakerConfig.class);

    @Bean
    CircuitBreaker ledgerBreaker() {
        CircuitBreaker breaker = CircuitBreaker.of("ledger", CircuitBreakerConfig.custom()
                .slidingWindowSize(20)                                    // judge the last 20 calls
                .minimumNumberOfCalls(10)                                 // but never on fewer than 10
                .failureRateThreshold(50)                                 // half of them failed: open
                .waitDurationInOpenState(Duration.ofSeconds(5))           // then leave the ledger alone for 5 s
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(3)                 // 3 probes decide: close or open again
                .build());
        breaker.getEventPublisher().onStateTransition(e ->
                log.warn("ledger circuit breaker: {}", e.getStateTransition()));
        return breaker;
    }
}
