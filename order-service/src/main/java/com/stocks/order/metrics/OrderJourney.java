package com.stocks.order.metrics;

import com.stocks.contracts.EngineTimes;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Follows every order from "received" to "the trader can see the result" and measures each stage.
 *
 * Only the sum would tell us THAT we are slow. The stages tell us WHERE, and that is the only question that helps:
 * making the engine twice as fast is worthless if orders spend 95% of their time waiting in front of MySQL.
 *
 * The first stages happen in this process and use nanoTime. The others cross to the engine and back, and compare the
 * clocks of two processes. That is fine on one machine; between two machines clocks differ by milliseconds, and you'd
 * measure the difference between the clocks instead.
 */
@Component
public class OrderJourney {

    public enum Stage {
        /** the ledger reserves the money: HTTP and a MySQL transaction */
        RESERVE,
        /** order and outbox row are stored */
        SAVE,
        /** waiting in the outbox until the relay has put it into Kafka */
        LINE_UP,
        /** from Kafka into the engine */
        TRAVEL,
        /** the engine itself */
        MATCH,
        /** the engine's answer: Kafka, then our database */
        RETURN,
        /** everything together */
        TOTAL
    }

    /** Times in microseconds. */
    public record StageTimes(Stage stage, long count, long p50, long p99) {
    }

    public record Report(List<StageTimes> stages, int[] ordersPerSecond, int[] tradesPerSecond) {
    }

    private static final int MOST_UNDERWAY = 20_000;

    private final Clock clock;
    private final Map<Stage, RecentTimes> recent = new EnumMap<>(Stage.class);
    private final Map<Stage, Timer> timers = new EnumMap<>(Stage.class); // the same numbers for Prometheus
    private final PerSecond orders;
    private final PerSecond trades;

    /** When an order went into Kafka, until its first answer comes back. Only for measuring, so losing it is harmless. */
    private final Map<Long, Instant> underway = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Instant> eldest) {
            return size() > MOST_UNDERWAY;
        }
    });

    public OrderJourney(Clock clock, MeterRegistry registry) {
        this.clock = clock;
        this.orders = new PerSecond(clock);
        this.trades = new PerSecond(clock);
        for (Stage stage : Stage.values()) {
            recent.put(stage, new RecentTimes(System::nanoTime));
            timers.put(stage, Timer.builder("orders.stage").tag("stage", stage.name().toLowerCase(Locale.ROOT))
                    .description("Time an order spends in one stage of its journey")
                    .publishPercentileHistogram()
                    .minimumExpectedValue(Duration.ofNanos(1_000)).maximumExpectedValue(Duration.ofSeconds(10))
                    .register(registry));
        }
    }

    public void took(Stage stage, long nanos) {
        recent.get(stage).record(nanos);
        timers.get(stage).record(Math.max(0, nanos), TimeUnit.NANOSECONDS);
    }

    public void accepted() {
        orders.count();
    }

    public void traded() {
        trades.count();
    }

    public void linedUp(long orderId, Instant savedAt) {
        Instant now = clock.instant();
        took(Stage.LINE_UP, Duration.between(savedAt, now).toNanos());
        underway.put(orderId, now);
    }

    /** @param times the engine's postmark, null if there is none */
    public void answered(long orderId, EngineTimes times) {
        Instant sent = underway.remove(orderId);
        if (sent == null || times == null) {
            return; // a later event of the same order, or one from before we were started
        }
        long now = micros(clock.instant());
        took(Stage.TRAVEL, (times.receivedAtMicros() - micros(sent)) * 1_000);
        took(Stage.MATCH, times.handledInNanos());
        took(Stage.RETURN, (now - times.receivedAtMicros()) * 1_000 - times.handledInNanos());
        took(Stage.TOTAL, (now - orderId) * 1_000); // an order ID IS the moment the order arrived
    }

    /** @param seconds how far to look back for the stage times: 10 to 60 */
    public Report report(int seconds) {
        return new Report(Arrays.stream(Stage.values()).map(s -> {
            RecentTimes.Summary t = recent.get(s).summary(seconds);
            return new StageTimes(s, t.count(), t.p50(), t.p99());
        }).toList(), orders.lastMinute(), trades.lastMinute());
    }

    private static long micros(Instant i) {
        return i.getEpochSecond() * 1_000_000 + i.getNano() / 1_000;
    }
}
