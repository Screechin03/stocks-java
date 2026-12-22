package com.stocks.order.ledger;

import com.stocks.contracts.Side;
import com.stocks.order.ledger.LedgerClient.HoldOutcome;
import com.stocks.order.ledger.LedgerClient.HoldRequest;
import com.stocks.order.ledger.LedgerClient.LedgerUnavailableException;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** The client against a tiny real HTTP server that answers whatever status we tell it to. */
class HttpLedgerClientTest {

    private final AtomicInteger requests = new AtomicInteger();
    private volatile int answer = 201;
    private volatile String problem; // the JSON body of the answer, or none
    private HttpServer server;
    private CircuitBreaker breaker;
    private HttpLedgerClient client;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] body = problem == null ? null : problem.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/problem+json");
            exchange.sendResponseHeaders(answer, body == null ? -1 : body.length);
            if (body != null) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        breaker = new LedgerBreakerConfig().ledgerBreaker();
        client = new HttpLedgerClient(RestClient.builder(),
                "http://127.0.0.1:" + server.getAddress().getPort(), breaker);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private HoldOutcome hold() {
        return client.placeHold(new HoldRequest(1, "alice", "TCS", Side.BUY, 1, 350_000));
    }

    @Test
    void afterRepeatedFailuresTheBreakerOpensAndStopsCallingTheLedger() {
        answer = 500;
        for (int i = 0; i < 10; i++) {
            assertThrows(LedgerUnavailableException.class, this::hold);
        }
        assertEquals(CircuitBreaker.State.OPEN, breaker.getState());

        assertThrows(LedgerUnavailableException.class, this::hold);
        assertEquals(10, requests.get(), "the 11th call failed instantly, without touching the network");

        answer = 201;                               // the ledger recovers
        breaker.transitionToHalfOpenState();        // (what happens by itself after 5 s)
        for (int i = 0; i < 3; i++) {
            assertEquals(HoldOutcome.HELD, hold());
        }
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
    }

    @Test
    void insufficientFundsIsAnAnswerNotAFailure() {
        answer = 422;
        for (int i = 0; i < 30; i++) {
            assertEquals(HoldOutcome.INSUFFICIENT_FUNDS, hold());
        }
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
    }

    /** The text of a refusal is for people and may change. Programs go by its code. */
    @Test
    void theCodeInTheBodySaysWhyTheLedgerRefused() {
        answer = 422;
        problem = "{\"title\":\"Refused\",\"detail\":\"any text\",\"code\":\"OWNS_SHARES\"}";
        assertEquals(HoldOutcome.OWNS_SHARES, hold());

        problem = "{\"detail\":\"other text\",\"code\":\"NOTHING_TO_BUY_BACK\"}";
        assertEquals(HoldOutcome.NOTHING_TO_BUY_BACK, hold());

        problem = "{\"detail\":\"an older ledger, without codes\"}";
        assertEquals(HoldOutcome.INSUFFICIENT_FUNDS, hold());
        assertEquals(CircuitBreaker.State.CLOSED, breaker.getState());
    }
}
