package com.stocks.bench;

import com.stocks.engine.MatchingEngine;
import org.HdrHistogram.Histogram;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

/**
 * How long does the UNLUCKY order wait? Throughput hides that: a garbage collection that stops the engine for 20 ms
 * hardly changes the average, but everybody who sent an order in those 20 ms notices.
 *
 * Commands arrive at a fixed rate, and the time counts from when a command SHOULD have started. If one pause delays
 * the next 2000 commands, all 2000 are slow, as they would be for real people. Measuring only from when the command
 * really started would report one slow one and 1999 fast ones. That mistake has a name: coordinated omission.
 */
public final class EngineLatency {

    public static void main(String[] args) {
        int perSecond = Integer.parseInt(args[0]);
        int seconds = Integer.parseInt(args[1]);
        MatchingEngine engine = new MatchingEngine();
        Flow flow = new Flow("RELIANCE");
        for (int i = 0; i < 2_000_000; i++) EngineBenchmark.apply(engine, flow.next()); // warm up the JIT

        long collections = collections();
        Histogram waits = new Histogram(3);
        long gap = 1_000_000_000L / perSecond;
        long due = System.nanoTime();
        for (long i = (long) perSecond * seconds; i > 0; i--) {
            while (System.nanoTime() < due) Thread.onSpinWait();
            EngineBenchmark.apply(engine, flow.next());
            waits.recordValue(System.nanoTime() - due);
            due += gap;
        }
        System.out.printf("%-12s p50 %6.1f  p99 %6.1f  p99.9 %7.1f  p99.99 %8.1f  worst %9.1f microseconds, %d collections%n",
                args[2], waits.getValueAtPercentile(50) / 1e3, waits.getValueAtPercentile(99) / 1e3,
                waits.getValueAtPercentile(99.9) / 1e3, waits.getValueAtPercentile(99.99) / 1e3,
                waits.getMaxValue() / 1e3, collections() - collections);
    }

    private static long collections() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).sum();
    }
}
