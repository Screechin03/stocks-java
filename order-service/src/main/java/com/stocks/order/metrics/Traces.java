package com.stocks.order.metrics;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Carries a TRACE across the outbox.
 *
 * A trace is the story of one request through all services. It works because every call passes on a small header,
 * {@code traceparent: 00-<trace id>-<span id>-01}. HTTP calls and Kafka listeners do that by themselves. The outbox
 * breaks the chain: the request ends when the order is in MySQL, and another thread sends it to Kafka later. So the
 * header is stored in the outbox row and picked up again by the relay.
 */
@Component
public class Traces {

    public static final String HEADER = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    public Traces(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    private TraceContext span(String parent, String name, Instant since) {
        Span span = propagator.extract(Map.of(HEADER, parent), Map::get).name(name)
                .startTimestamp(since.getEpochSecond() * 1_000_000 + since.getNano() / 1_000, TimeUnit.MICROSECONDS)
                .start();
        span.end();
        return span.context();
    }

    /** The current position in the trace, or null if nobody is recording this request (the normal case). */
    public String current() {
        Span span = tracer.currentSpan();
        TraceContext context = span == null ? null : span.context();
        return context == null || !Boolean.TRUE.equals(context.sampled()) ? null
                : "00-" + context.traceId() + "-" + context.spanId() + "-01";
    }

    /** Records that we worked on a Kafka message, from {@code since} until now. Nothing happens if it isn't traced. */
    public void handled(Headers headers, String what, Instant since) {
        Header parent = headers.lastHeader(HEADER);
        if (parent != null) {
            span(new String(parent.value(), StandardCharsets.US_ASCII), what, since);
        }
    }

    /** Records the time a message spent in the outbox. @return the header for the next one in the chain */
    public String waited(String parent, Instant since) {
        if (parent == null) {
            return null;
        }
        TraceContext context = span(parent, "wait in outbox", since);
        return "00-" + context.traceId() + "-" + context.spanId() + "-01";
    }
}
