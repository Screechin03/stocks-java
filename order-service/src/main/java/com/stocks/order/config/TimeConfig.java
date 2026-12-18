package com.stocks.order.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * @Bean vs @Component: we can't put @Component on java.time.Clock (it's a JDK class we don't own),
 * so we declare a factory method and Spring registers whatever it returns as a bean.
 *
 * Why inject a Clock at all? Code that calls Instant.now() directly can't be tested with a fixed time.
 *
 * Phase 4: instants are truncated to MICROseconds, because MySQL DATETIME(6) stores microseconds. With nanoseconds,
 * a saved-then-loaded timestamp would differ from the original and equals() checks would fail mysteriously.
 * (Not Clock.tick(..., 1µs): on JDK 21 its millis() divides by zero for sub-millisecond ticks.)
 *
 * @EnableScheduling turns on @Scheduled methods (the OutboxRelay).
 */
@Configuration
@EnableScheduling
public class TimeConfig {

    @Bean
    public Clock clock() {
        return new MicrosecondClock(Clock.systemUTC());
    }

    static final class MicrosecondClock extends Clock {
        private final Clock base;

        MicrosecondClock(Clock base) {
            this.base = base;
        }

        @Override
        public Instant instant() {
            return base.instant().truncatedTo(ChronoUnit.MICROS);
        }

        @Override
        public long millis() {
            return base.millis();
        }

        @Override
        public ZoneId getZone() {
            return base.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MicrosecondClock(base.withZone(zone));
        }
    }
}
