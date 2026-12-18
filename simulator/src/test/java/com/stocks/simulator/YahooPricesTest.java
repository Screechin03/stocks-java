package com.stocks.simulator;

import com.stocks.simulator.PriceSource.SourceUnavailable;
import com.stocks.simulator.PriceSource.Unsuitable;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Against a local server that answers like Yahoo did on 19 December 2026. Tests never call the real one. */
class YahooPricesTest {

    private HttpServer server;
    private YahooPrices yahoo;
    private int status = 200;
    private String body;
    private String asked;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", e -> {
            asked = e.getRequestURI().toString();
            byte[] bytes = body.getBytes();
            e.getResponseHeaders().add("Content-Type", "application/json");
            e.sendResponseHeaders(status, bytes.length);
            e.getResponseBody().write(bytes);
            e.close();
        });
        server.start();
        yahoo = new YahooPrices(RestClient.builder(), "http://localhost:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static String answer(String currency, String type) {
        return """
                {"chart":{"result":[{"meta":{"currency":"%s","symbol":"^NSEI","instrumentType":"%s","shortName":"NIFTY 50",
                "regularMarketPrice":25728.55,"chartPreviousClose":25666.7,"regularMarketTime":1797588680,"somethingNew":1,
                "currentTradingPeriod":{"regular":{"timezone":"IST","start":1797565500,"end":1797588000,"gmtoffset":19800}}},
                "timestamp":[1797565500,1797565560,1797565620],
                "indicators":{"quote":[{"close":[25588.94921875,null,25566.75]}]}}],"error":null}}""".formatted(currency, type);
    }

    @Test
    void readsPriceAndSession() {
        body = answer("INR", "INDEX");
        Reference r = yahoo.look("^NSEI").orElseThrow();
        assertEquals("/v8/finance/chart/%5ENSEI?interval=1m&range=1d", asked);
        assertEquals(2_572_855, r.price());
        assertEquals(2_566_670, r.previousClose());
        assertEquals(List.of(2_558_895L, 2_556_675L), r.minutes(), "minutes without a trade are skipped");
    }

    @Test
    void foreignIndicesAreFineForeignSharesAreNot() {
        body = answer("USD", "INDEX");
        assertTrue(yahoo.look("^GSPC").isPresent());
        body = answer("USD", "EQUITY");
        assertThrows(Unsuitable.class, () -> yahoo.look("AAPL"));
    }

    @Test
    void tellsUnknownFromUnavailable() {
        body = "{}";
        status = 404;
        assertTrue(yahoo.look("NOPE").isEmpty());
        status = 429;
        assertThrows(SourceUnavailable.class, () -> yahoo.look("^NSEI"));
        status = 200;
        body = "<html>Are you a robot?</html>";
        assertThrows(SourceUnavailable.class, () -> yahoo.look("^NSEI"));
    }
}
