package com.stocks.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Agents that work on the exchange the way a person would: through its public API, with that person's token.
 * The model (Gemini) only ever proposes; plain Java checks, executes, measures and judges.
 */
@SpringBootApplication
public class AgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Agents mostly WAIT (for the model, for backtests, for the market): one virtual thread each costs almost nothing. */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService agentThreads() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
