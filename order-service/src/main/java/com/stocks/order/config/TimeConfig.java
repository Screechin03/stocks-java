package com.stocks.order.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * @Bean vs @Component: we can't put @Component on java.time.Clock (it's a JDK class we don't own),
 * so we declare a factory method and Spring registers whatever it returns as a bean.
 *
 * Why inject a Clock at all? Code that calls Instant.now() directly can't be tested with a fixed time.
 * Code that asks for a Clock can be handed Clock.fixed(...) in a test.
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
