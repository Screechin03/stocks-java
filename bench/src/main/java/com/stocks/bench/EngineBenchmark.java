package com.stocks.bench;

import com.stocks.contracts.MessageCodec;
import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.engine.MatchingEngine;
import com.stocks.engine.Order;
import com.stocks.engine.OrderType;
import com.stocks.engine.Side;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.util.concurrent.TimeUnit;

/**
 * How many commands can ONE thread do per second?
 *
 * Why not simply a loop with two System.nanoTime() calls? The JIT compiler would fool us: the first thousands of rounds
 * run interpreted (too slow), and a result that nobody uses may be optimised away completely (too fast). JMH warms up
 * first, uses a fresh JVM, and "consumes" whatever the method returns.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class EngineBenchmark {

    private MatchingEngine engine;
    private Flow flow;
    private OrderCommand sample;
    private String sampleJson;

    @Setup
    public void setUp() {
        engine = new MatchingEngine();
        flow = new Flow("RELIANCE");
        flow.take(5_000).forEach(c -> apply(engine, c));
        sample = new NewOrder(1_797_621_661_691_025L, "RELIANCE", com.stocks.contracts.Side.BUY,
                com.stocks.contracts.OrderType.LIMIT, 250_000, 10);
        sampleJson = MessageCodec.encode(sample);
    }

    /** Only matching. */
    @Benchmark
    public Object match() {
        return apply(engine, flow.next());
    }

    /** Only turning one command from JSON into an object, which happens before every match. */
    @Benchmark
    public Object readJson() {
        return MessageCodec.decodeCommand(sampleJson);
    }

    static Object apply(MatchingEngine engine, OrderCommand command) {
        return switch (command) {
            case NewOrder n -> engine.submit(new Order(n.orderId(), n.symbol(), Side.valueOf(n.side().name()),
                    OrderType.valueOf(n.type().name()), n.pricePaise(), n.quantity()));
            case CancelOrder c -> engine.cancel(c.symbol(), c.orderId());
        };
    }
}
