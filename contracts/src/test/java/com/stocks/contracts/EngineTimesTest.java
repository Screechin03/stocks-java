package com.stocks.contracts;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EngineTimesTest {

    @Test
    void survivesTheTripThroughAKafkaHeader() {
        EngineTimes times = new EngineTimes(1_797_621_661_691_025L, 420);
        assertEquals(times, EngineTimes.fromBytes(times.toBytes()));
    }
}
