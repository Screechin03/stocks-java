package com.stocks.strategy.past;

import com.stocks.strategy.Bar;
import com.sun.net.httpserver.HttpServer;
import com.stocks.strategy.past.PastPrices.NoPrices;
import com.stocks.strategy.past.PastPrices.Period;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PastPricesTest {

    private static final List<Bar> BARS = List.of(new Bar(1, 2, 3, 1, 2));

    @Test
    void asksTheSourceOnceAndSurvivesItGoingAway() {
        AtomicInteger asked = new AtomicInteger();
        Instant[] now = {Instant.EPOCH};
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId z) { return this; }
            @Override public Instant instant() { return now[0]; }
        };
        PastPrices past = new PastPrices((ticker, period) -> {
            if (asked.incrementAndGet() > 1) throw new NoPrices("down", null);
            return BARS;
        }, clock);

        assertEquals(BARS, past.of("^NSEI", Period.ONE_MONTH));
        assertEquals(BARS, past.of("^NSEI", Period.ONE_MONTH));
        assertEquals(1, asked.get());
        now[0] = now[0].plusSeconds(3600);
        assertEquals(BARS, past.of("^NSEI", Period.ONE_MONTH));
        assertEquals(2, asked.get());
        assertThrows(NoPrices.class, () -> past.of("UNKNOWN", Period.ONE_MONTH));
    }

    @Test
    void readsYahoosAnswerAndSkipsDaysWithoutTrades() throws IOException {
        byte[] answer = """
                {"chart":{"result":[{"timestamp":[100,200,300],"indicators":{"quote":[{
                 "open":[10.004,null,12],"high":[11,null,13.5],"low":[9.5,null,11],"close":[10.5,null,13]}]}}]}}
                """.getBytes(StandardCharsets.UTF_8);
        String[] asked = new String[1];
        HttpServer yahoo = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        yahoo.createContext("/", e -> {
            asked[0] = e.getRequestURI().toString();
            e.getResponseHeaders().add("Content-Type", "application/json");
            e.sendResponseHeaders(asked[0].contains("NONE") ? 404 : 200, answer.length);
            e.getResponseBody().write(answer);
            e.close();
        });
        yahoo.start();
        try {
            YahooHistory history = new YahooHistory(RestClient.builder(), "http://127.0.0.1:" + yahoo.getAddress().getPort());
            assertEquals(List.of(new Bar(100, 1000, 1100, 950, 1050), new Bar(300, 1200, 1350, 1100, 1300)),
                    history.load("^NSEI", Period.FIVE_YEARS));
            assertEquals("/v8/finance/chart/%5ENSEI?interval=1d&range=5y", asked[0]);
            assertThrows(NoPrices.class, () -> history.load("NONE", Period.FIVE_YEARS));
        } finally {
            yahoo.stop(0);
        }
    }
}
