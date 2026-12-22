package com.stocks.engineservice;

import com.stocks.contracts.EngineTimes;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.propagation.Propagator;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Measures the engine from the OUTSIDE. The engine itself must never look at a clock: it would stop being
 * deterministic, and replaying the log would no longer give the same books.
 */
@Component
class Stopwatch {

    private static final String TRACE = "traceparent";

    private final Timer matching;
    private final Propagator propagator;

    Stopwatch(MeterRegistry registry, Propagator propagator) {
        this.matching = Timer.builder("engine.match").description("Matching one command, without Kafka")
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofNanos(500)).maximumExpectedValue(Duration.ofMillis(100))
                .register(registry);
        this.propagator = propagator;
    }

    /**
     * @param receivedAtMicros when the batch arrived
     * @param nanos            how long this one command took
     * @return what to write on every event of this command
     */
    Postmark stamp(ConsumerRecord<String, String> command, long receivedAtMicros, long nanos) {
        matching.record(nanos, TimeUnit.NANOSECONDS);
        byte[] times = new EngineTimes(receivedAtMicros, nanos).toBytes();
        Header trace = command.headers().lastHeader(TRACE);
        if (trace == null) {
            return new Postmark(times, null); // nobody is following this order: the normal case, so it has to be free
        }
        Span span = propagator.extract(command.headers(), Stopwatch::read).name("match")
                .startTimestamp(receivedAtMicros, TimeUnit.MICROSECONDS).start();
        span.end();
        String next = "00-" + span.context().traceId() + "-" + span.context().spanId() + "-01";
        return new Postmark(times, next.getBytes(StandardCharsets.US_ASCII));
    }

    private static String read(Headers headers, String key) {
        Header h = headers.lastHeader(key);
        return h == null ? null : new String(h.value(), StandardCharsets.US_ASCII);
    }

    record Postmark(byte[] times, byte[] trace) {

        ProducerRecord<String, String> on(ProducerRecord<String, String> event) {
            event.headers().add(EngineTimes.HEADER, times);
            if (trace != null) event.headers().add(TRACE, trace);
            return event;
        }
    }
}
