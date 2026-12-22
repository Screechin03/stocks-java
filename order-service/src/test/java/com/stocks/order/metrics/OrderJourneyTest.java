package com.stocks.order.metrics;

import com.stocks.contracts.EngineTimes;
import com.stocks.order.metrics.OrderJourney.Stage;
import com.stocks.order.metrics.OrderJourney.StageTimes;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OrderJourneyTest {

    private static final Instant START = Instant.parse("2026-12-19T10:00:00Z");
    private static final long ID = START.getEpochSecond() * 1_000_000; // an order ID is the moment it arrived

    private Instant now = START;
    private final OrderJourney journey = new OrderJourney(new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }, new SimpleMeterRegistry());

    private StageTimes stage(Stage stage) {
        return journey.report(60).stages().stream().filter(s -> s.stage() == stage).findFirst().orElseThrow();
    }

    @Test
    void splitsTheTimeBetweenArrivingAndTheAnswer() {
        now = START.plusMillis(30);                       // received at 0, saved at 10, in Kafka at 30
        journey.linedUp(ID, START.plusMillis(10));
        now = START.plusMillis(50);                       // engine got it at 35, our database knows at 50
        journey.answered(ID, new EngineTimes(ID + 35_000, 2_000_000));

        assertEquals(20_000, stage(Stage.LINE_UP).p50(), 200);
        assertEquals(5_000, stage(Stage.TRAVEL).p50(), 50);
        assertEquals(2_000, stage(Stage.MATCH).p50(), 20);
        assertEquals(13_000, stage(Stage.RETURN).p50(), 130);
        assertEquals(50_000, stage(Stage.TOTAL).p50(), 500);
    }

    @Test
    void onlyTheFirstAnswerCounts() {
        journey.linedUp(ID, START);
        journey.answered(ID, new EngineTimes(ID, 0));
        now = START.plusSeconds(60 * 60);                 // a resting order that is cancelled an hour later
        journey.answered(ID, new EngineTimes(ID, 0));
        journey.answered(ID + 1, null);                   // an event from before engines had postmarks

        assertEquals(1, stage(Stage.TOTAL).count());
    }
}
