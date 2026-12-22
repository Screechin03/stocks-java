package com.stocks.ledger.messaging;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.propagation.Propagator;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Adds our step to the trace of an order. By hand, because Spring can't: one batch belongs to many different traces. */
@Component
class Traces {

    private static final String HEADER = "traceparent";

    private final Propagator propagator;

    Traces(Propagator propagator) {
        this.propagator = propagator;
    }

    void handled(Headers headers, String what, Instant since) {
        Header parent = headers.lastHeader(HEADER);
        if (parent == null) {
            return; // not traced: the normal case
        }
        Span span = propagator.extract(Map.of(HEADER, new String(parent.value(), StandardCharsets.US_ASCII)), Map::get)
                .name(what)
                .startTimestamp(since.getEpochSecond() * 1_000_000 + since.getNano() / 1_000, TimeUnit.MICROSECONDS)
                .start();
        span.end();
    }
}
